pub mod doh;
pub mod packet;

use once_cell::sync::Lazy;
use std::os::unix::io::RawFd;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;

struct ActiveTunnel {
    session_id: u64,
    wake_write_fd: RawFd,
    resolver: Arc<doh::DohResolver>,
    join_handle: Option<thread::JoinHandle<()>>,
}

static SESSION_SEQ: AtomicU64 = AtomicU64::new(1);
static QUERIES_OK: AtomicU64 = AtomicU64::new(0);
static QUERIES_FAIL: AtomicU64 = AtomicU64::new(0);
static ACTIVE_TUNNEL: Lazy<Mutex<Option<ActiveTunnel>>> = Lazy::new(|| Mutex::new(None));

pub fn get_stats() -> (u64, u64) {
    (
        QUERIES_OK.load(Ordering::Relaxed),
        QUERIES_FAIL.load(Ordering::Relaxed),
    )
}

pub fn test_provider(provider: &str, custom_url: &str) -> Result<u64, String> {
    let ep = doh::resolve_endpoint(provider, custom_url);
    let resolver = doh::DohResolver::new(ep);
    let query: [u8; 29] = [
        0x42, 0x24, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        7, b'e', b'x', b'a', b'm', b'p', b'l', b'e', 3, b'c', b'o', b'm', 0,
        0x00, 0x01, 0x00, 0x01,
    ];
    let t0 = std::time::Instant::now();
    if resolver.resolve(&query, &|_| true).is_some() {
        Ok(t0.elapsed().as_millis() as u64)
    } else {
        Err("Upstream DoH unreachable".to_string())
    }
}

/// Stop any running DNS VPN tunnel cleanly by writing to its wakeup pipe
/// and waiting for the reader thread to close `dup_tun` so Android releases `tun0` immediately.
pub fn stop_tunnel() {
    let prev = ACTIVE_TUNNEL.lock().ok().and_then(|mut g| g.take());
    if let Some(mut t) = prev {
        let b = [1u8];
        unsafe {
            libc::write(t.wake_write_fd, b.as_ptr() as *const libc::c_void, 1);
            libc::close(t.wake_write_fd);
        }
        t.resolver.flush_pool();
        if let Some(handle) = t.join_handle.take() {
            let _ = handle.join();
        }
    }
}

pub fn notify_network_changed() {
    if let Ok(guard) = ACTIVE_TUNNEL.lock() {
        if let Some(ref t) = *guard {
            t.resolver.flush_pool();
        }
    }
}

/// Start a new TUN DNS loop on a duplicated fd with strict `session_id` isolation
/// (an exiting old reader thread can NEVER tear down a newly started tunnel!).
pub fn start_tunnel<F>(tun_fd: RawFd, provider: &str, custom_url: &str, protect_fd: F) -> bool
where
    F: Fn(i32) -> bool + Send + Sync + 'static,
{
    stop_tunnel();

    let dup_tun = unsafe { libc::dup(tun_fd) };
    if dup_tun < 0 {
        return false;
    }

    let mut pipe_fds = [0i32; 2];
    if unsafe { libc::pipe(pipe_fds.as_mut_ptr()) } != 0 {
        unsafe { libc::close(dup_tun) };
        return false;
    }
    let wake_read_fd = pipe_fds[0];
    let wake_write_fd = pipe_fds[1];

    let ep = doh::resolve_endpoint(provider, custom_url);
    let resolver = Arc::new(doh::DohResolver::new(ep));
    let session_id = SESSION_SEQ.fetch_add(1, Ordering::SeqCst);

    if let Ok(mut guard) = ACTIVE_TUNNEL.lock() {
        *guard = Some(ActiveTunnel {
            session_id,
            wake_write_fd,
            resolver: resolver.clone(),
            join_handle: None,
        });
    }

    let protect_arc = Arc::new(protect_fd);
    let write_lock = Arc::new(Mutex::new(()));

    let spawned = thread::Builder::new()
        .name(format!("yue-dns-tun-{session_id}"))
        .spawn(move || {
            run_poll_loop(dup_tun, wake_read_fd, session_id, resolver, protect_arc, write_lock.clone());
            // Clear ACTIVE_TUNNEL under write_lock BEFORE closing dup_tun so no in-flight worker can write to a closed/reused FD!
            let _wguard = write_lock.lock();
            if let Ok(mut guard) = ACTIVE_TUNNEL.lock() {
                if guard.as_ref().map(|t| t.session_id) == Some(session_id) {
                    if let Some(t) = guard.take() {
                        unsafe { libc::close(t.wake_write_fd) };
                    }
                }
            }
            unsafe {
                libc::close(dup_tun);
                libc::close(wake_read_fd);
            }
        });

    match spawned {
        Ok(handle) => {
            if let Ok(mut guard) = ACTIVE_TUNNEL.lock() {
                if let Some(ref mut t) = *guard {
                    if t.session_id == session_id {
                        t.join_handle = Some(handle);
                    }
                }
            }
            true
        }
        Err(_) => {
            stop_tunnel();
            false
        }
    }
}

fn run_poll_loop<F>(
    tun_fd: RawFd,
    wake_read_fd: RawFd,
    session_id: u64,
    resolver: Arc<doh::DohResolver>,
    protect_fd: Arc<F>,
    write_lock: Arc<Mutex<()>>,
) where
    F: Fn(i32) -> bool + Send + Sync + 'static,
{
    let mut buf = [0u8; 4096];
    let mut pfds = [
        libc::pollfd {
            fd: tun_fd,
            events: libc::POLLIN,
            revents: 0,
        },
        libc::pollfd {
            fd: wake_read_fd,
            events: libc::POLLIN,
            revents: 0,
        },
    ];

    let inflight = Arc::new(AtomicU64::new(0));

    loop {
        pfds[0].revents = 0;
        pfds[1].revents = 0;
        let rc = unsafe { libc::poll(pfds.as_mut_ptr(), 2, -1) };
        if rc < 0 {
            let err = std::io::Error::last_os_error();
            if err.kind() == std::io::ErrorKind::Interrupted {
                continue;
            }
            break;
        }
        if (pfds[1].revents & (libc::POLLIN | libc::POLLHUP | libc::POLLERR)) != 0 {
            break;
        }
        if (pfds[0].revents & libc::POLLIN) == 0 {
            if (pfds[0].revents & (libc::POLLERR | libc::POLLHUP | libc::POLLNVAL)) != 0 {
                break;
            }
            continue;
        }

        let n = unsafe { libc::read(tun_fd, buf.as_mut_ptr() as *mut libc::c_void, buf.len()) };
        if n <= 0 {
            break;
        }
        let Some(query) = packet::parse_tun_dns_query(&buf[..n as usize]) else {
            if let Some(rst_pkt) = packet::build_tun_tcp_rst_reply(&buf[..n as usize]) {
                if let Ok(_g) = write_lock.lock() {
                    let still_active = ACTIVE_TUNNEL
                        .lock()
                        .ok()
                        .and_then(|g| g.as_ref().map(|t| t.session_id == session_id))
                        .unwrap_or(false);
                    if still_active {
                        unsafe {
                            libc::write(
                                tun_fd,
                                rst_pkt.as_ptr() as *const libc::c_void,
                                rst_pkt.len(),
                            );
                        }
                    }
                }
            }
            continue;
        };

        // Bound concurrency to 12 in-flight DNS queries
        if inflight.load(Ordering::Relaxed) >= 12 {
            continue;
        }
        inflight.fetch_add(1, Ordering::Relaxed);
        let res_cl = resolver.clone();
        let prot_cl = protect_fd.clone();
        let wlock = write_lock.clone();
        let inf_cl = inflight.clone();

        let _ = thread::Builder::new()
            .name("yue-doh-q".into())
            .spawn(move || {
                let resolved = res_cl.resolve(&query.payload, &*prot_cl);
                let dns_resp = match resolved {
                    Some(bytes) => {
                        QUERIES_OK.fetch_add(1, Ordering::Relaxed);
                        Some(bytes)
                    }
                    None => {
                        QUERIES_FAIL.fetch_add(1, Ordering::Relaxed);
                        packet::build_servfail_reply(&query.payload)
                    }
                };
                if let Some(resp_bytes) = dns_resp {
                    if let Some(reply_pkt) = packet::build_tun_dns_reply(&query, &resp_bytes) {
                        if let Ok(_g) = wlock.lock() {
                            let still_active = ACTIVE_TUNNEL
                                .lock()
                                .ok()
                                .and_then(|g| g.as_ref().map(|t| t.session_id == session_id))
                                .unwrap_or(false);
                            if still_active {
                                unsafe {
                                    libc::write(
                                        tun_fd,
                                        reply_pkt.as_ptr() as *const libc::c_void,
                                        reply_pkt.len(),
                                    );
                                }
                            }
                        }
                    }
                }
                inf_cl.fetch_sub(1, Ordering::Relaxed);
            });
    }
}
