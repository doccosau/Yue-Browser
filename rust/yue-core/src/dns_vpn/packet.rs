use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};

#[derive(Debug, Clone)]
pub struct ParsedDnsQuery {
    pub is_ipv6: bool,
    pub src_ip: IpAddr,
    pub dst_ip: IpAddr,
    pub src_port: u16,
    pub dst_port: u16,
    pub payload: Vec<u8>,
}

/// Parse an IPv4 or IPv6 UDP:53 packet from the TUN interface.
/// Rejects fragmented IPv4 packets and verifies total length bounds.
pub fn parse_tun_dns_query(pkt: &[u8]) -> Option<ParsedDnsQuery> {
    if pkt.is_empty() {
        return None;
    }
    let version = pkt[0] >> 4;
    match version {
        4 => parse_ipv4_udp(pkt),
        6 => parse_ipv6_udp(pkt),
        _ => None,
    }
}

fn parse_ipv4_udp(pkt: &[u8]) -> Option<ParsedDnsQuery> {
    if pkt.len() < 28 {
        return None;
    }
    let ihl = ((pkt[0] & 0x0F) as usize) * 4;
    if ihl < 20 || pkt.len() < ihl + 8 {
        return None;
    }
    let total_len = u16::from_be_bytes([pkt[2], pkt[3]]) as usize;
    if total_len < ihl + 8 || total_len > pkt.len() {
        return None;
    }
    // Reject fragmented IPv4 datagrams (MF flag or non-zero fragment offset)
    let frag = u16::from_be_bytes([pkt[6], pkt[7]]);
    if (frag & 0x3FFF) != 0 {
        return None;
    }
    if pkt[9] != 17 {
        return None; // UDP only for direct datagram path
    }
    let src_ip = IpAddr::V4(Ipv4Addr::new(pkt[12], pkt[13], pkt[14], pkt[15]));
    let dst_ip = IpAddr::V4(Ipv4Addr::new(pkt[16], pkt[17], pkt[18], pkt[19]));
    let src_port = u16::from_be_bytes([pkt[ihl], pkt[ihl + 1]]);
    let dst_port = u16::from_be_bytes([pkt[ihl + 2], pkt[ihl + 3]]);
    if dst_port != 53 {
        return None;
    }
    let udp_len = u16::from_be_bytes([pkt[ihl + 4], pkt[ihl + 5]]) as usize;
    if udp_len < 12 + 8 || ihl + udp_len > total_len {
        return None;
    }
    let payload = pkt[ihl + 8..ihl + udp_len].to_vec();
    Some(ParsedDnsQuery {
        is_ipv6: false,
        src_ip,
        dst_ip,
        src_port,
        dst_port,
        payload,
    })
}

fn parse_ipv6_udp(pkt: &[u8]) -> Option<ParsedDnsQuery> {
    if pkt.len() < 48 {
        return None;
    }
    let payload_len = u16::from_be_bytes([pkt[4], pkt[5]]) as usize;
    if payload_len < 20 || 40 + payload_len > pkt.len() {
        return None;
    }
    let mut next_hdr = pkt[6];
    let mut offset = 40usize;
    let end_limit = 40 + payload_len;
    // Skip standard IPv6 extension headers (Hop-by-Hop=0, Routing=43, Fragment=44, DestOpts=60)
    for _ in 0..4 {
        match next_hdr {
            17 => break,
            0 | 43 | 60 => {
                if offset + 2 > end_limit {
                    return None;
                }
                next_hdr = pkt[offset];
                let ext_len = (pkt[offset + 1] as usize + 1) * 8;
                offset += ext_len;
                if offset > end_limit {
                    return None;
                }
            }
            44 => {
                if offset + 8 > end_limit {
                    return None;
                }
                next_hdr = pkt[offset];
                offset += 8;
            }
            _ => return None,
        }
    }
    if next_hdr != 17 || offset + 8 > end_limit {
        return None;
    }
    let mut src_bytes = [0u8; 16];
    let mut dst_bytes = [0u8; 16];
    src_bytes.copy_from_slice(&pkt[8..24]);
    dst_bytes.copy_from_slice(&pkt[24..40]);
    let src_port = u16::from_be_bytes([pkt[offset], pkt[offset + 1]]);
    let dst_port = u16::from_be_bytes([pkt[offset + 2], pkt[offset + 3]]);
    if dst_port != 53 {
        return None;
    }
    let udp_len = u16::from_be_bytes([pkt[offset + 4], pkt[offset + 5]]) as usize;
    if udp_len < 20 || offset + udp_len > end_limit {
        return None;
    }
    let payload = pkt[offset + 8..offset + udp_len].to_vec();
    Some(ParsedDnsQuery {
        is_ipv6: true,
        src_ip: IpAddr::V6(Ipv6Addr::from(src_bytes)),
        dst_ip: IpAddr::V6(Ipv6Addr::from(dst_bytes)),
        src_port,
        dst_port,
        payload,
    })
}

fn internet_checksum(mut sum: u32, data: &[u8]) -> u16 {
    let mut i = 0;
    while i + 1 < data.len() {
        sum += u16::from_be_bytes([data[i], data[i + 1]]) as u32;
        i += 2;
    }
    if i < data.len() {
        sum += (data[i] as u32) << 8;
    }
    while (sum >> 16) != 0 {
        sum = (sum & 0xFFFF) + (sum >> 16);
    }
    !(sum as u16)
}

/// Build an IPv4 or IPv6 UDP reply packet swapping src/dst endpoints.
/// Enforces MTU <= 4096 bytes.
pub fn build_tun_dns_reply(query: &ParsedDnsQuery, dns_resp: &[u8]) -> Option<Vec<u8>> {
    if dns_resp.len() < 12 {
        return None;
    }
    match (query.dst_ip, query.src_ip) {
        (IpAddr::V4(src_v4), IpAddr::V4(dst_v4)) => {
            let udp_len = 8 + dns_resp.len();
            let total_len = 20 + udp_len;
            if total_len > 4096 {
                return None;
            }
            let mut out = vec![0u8; total_len];
            out[0] = 0x45;
            out[2..4].copy_from_slice(&(total_len as u16).to_be_bytes());
            out[6] = 0x40; // DF
            out[8] = 64;   // TTL
            out[9] = 17;   // UDP
            out[12..16].copy_from_slice(&src_v4.octets());
            out[16..20].copy_from_slice(&dst_v4.octets());
            let ip_csum = internet_checksum(0, &out[0..20]);
            out[10..12].copy_from_slice(&ip_csum.to_be_bytes());

            out[20..22].copy_from_slice(&query.dst_port.to_be_bytes());
            out[22..24].copy_from_slice(&query.src_port.to_be_bytes());
            out[24..26].copy_from_slice(&(udp_len as u16).to_be_bytes());
            out[28..].copy_from_slice(dns_resp);

            // RFC 768 UDP pseudo-header checksum
            let mut psum: u32 = 0;
            for chunk in src_v4.octets().chunks_exact(2) {
                psum += u16::from_be_bytes([chunk[0], chunk[1]]) as u32;
            }
            for chunk in dst_v4.octets().chunks_exact(2) {
                psum += u16::from_be_bytes([chunk[0], chunk[1]]) as u32;
            }
            psum += 17u32 + udp_len as u32;
            let mut ucsum = internet_checksum(psum, &out[20..]);
            if ucsum == 0 {
                ucsum = 0xFFFF;
            }
            out[26..28].copy_from_slice(&ucsum.to_be_bytes());
            Some(out)
        }
        (IpAddr::V6(src_v6), IpAddr::V6(dst_v6)) => {
            let udp_len = 8 + dns_resp.len();
            let total_len = 40 + udp_len;
            if total_len > 4096 {
                return None;
            }
            let mut out = vec![0u8; total_len];
            out[0] = 0x60; // Version 6
            out[4..6].copy_from_slice(&(udp_len as u16).to_be_bytes());
            out[6] = 17;   // Next Header: UDP
            out[7] = 64;   // Hop Limit
            out[8..24].copy_from_slice(&src_v6.octets());
            out[24..40].copy_from_slice(&dst_v6.octets());

            out[40..42].copy_from_slice(&query.dst_port.to_be_bytes());
            out[42..44].copy_from_slice(&query.src_port.to_be_bytes());
            out[44..46].copy_from_slice(&(udp_len as u16).to_be_bytes());
            out[48..].copy_from_slice(dns_resp);

            // RFC 8200 mandatory IPv6 UDP checksum
            let mut psum: u32 = 0;
            for chunk in src_v6.octets().chunks_exact(2) {
                psum += u16::from_be_bytes([chunk[0], chunk[1]]) as u32;
            }
            for chunk in dst_v6.octets().chunks_exact(2) {
                psum += u16::from_be_bytes([chunk[0], chunk[1]]) as u32;
            }
            psum += 17u32 + udp_len as u32;
            let mut ucsum = internet_checksum(psum, &out[40..]);
            if ucsum == 0 {
                ucsum = 0xFFFF;
            }
            out[46..48].copy_from_slice(&ucsum.to_be_bytes());
            Some(out)
        }
        _ => None,
    }
}

/// Build an immediate TCP RST/ACK packet for incoming TCP packets on the TUN
/// (e.g., Android Private DNS DoT probes to port 853 or TCP:53 fallback),
/// preventing 10-15s SYN timeouts and "Private DNS server cannot be accessed".
pub fn build_tun_tcp_rst_reply(pkt: &[u8]) -> Option<Vec<u8>> {
    if pkt.is_empty() {
        return None;
    }
    match pkt[0] >> 4 {
        4 => build_ipv4_tcp_rst(pkt),
        6 => build_ipv6_tcp_rst(pkt),
        _ => None,
    }
}

fn tcp_rst_seq_ack_flags(in_seq: u32, in_ack: u32, in_flags: u8, payload_len: u32) -> (u32, u32, u8) {
    if (in_flags & 0x10) != 0 {
        (in_ack, 0, 0x04) // RST
    } else {
        let mut seg_len = payload_len;
        if (in_flags & 0x02) != 0 {
            seg_len = seg_len.wrapping_add(1); // SYN
        }
        if (in_flags & 0x01) != 0 {
            seg_len = seg_len.wrapping_add(1); // FIN
        }
        (0, in_seq.wrapping_add(seg_len.max(1)), 0x14) // RST | ACK
    }
}

fn build_ipv4_tcp_rst(pkt: &[u8]) -> Option<Vec<u8>> {
    if pkt.len() < 40 || pkt[9] != 6 {
        return None;
    }
    let ihl = ((pkt[0] & 0x0F) as usize) * 4;
    if ihl < 20 || pkt.len() < ihl + 20 {
        return None;
    }
    let total_len = u16::from_be_bytes([pkt[2], pkt[3]]) as usize;
    if total_len < ihl + 20 || total_len > pkt.len() {
        return None;
    }
    let frag = u16::from_be_bytes([pkt[6], pkt[7]]);
    if (frag & 0x3FFF) != 0 {
        return None;
    }
    let tcp = &pkt[ihl..total_len];
    let tcp_hdr_len = ((tcp[12] >> 4) as usize) * 4;
    if tcp_hdr_len < 20 || tcp_hdr_len > tcp.len() {
        return None;
    }
    let in_flags = tcp[13];
    if (in_flags & 0x04) != 0 {
        return None; // Never RST an RST
    }
    let in_seq = u32::from_be_bytes([tcp[4], tcp[5], tcp[6], tcp[7]]);
    let in_ack = u32::from_be_bytes([tcp[8], tcp[9], tcp[10], tcp[11]]);
    let payload_len = (tcp.len() - tcp_hdr_len) as u32;
    let (out_seq, out_ack, out_flags) = tcp_rst_seq_ack_flags(in_seq, in_ack, in_flags, payload_len);

    let mut out = vec![0u8; 40];
    out[0] = 0x45;
    out[2..4].copy_from_slice(&40u16.to_be_bytes());
    out[6] = 0x40;
    out[8] = 64;
    out[9] = 6; // TCP
    out[12..16].copy_from_slice(&pkt[16..20]); // swap src/dst
    out[16..20].copy_from_slice(&pkt[12..16]);
    let ip_csum = internet_checksum(0, &out[0..20]);
    out[10..12].copy_from_slice(&ip_csum.to_be_bytes());

    out[20..22].copy_from_slice(&tcp[2..4]); // src_port = dst_port
    out[22..24].copy_from_slice(&tcp[0..2]); // dst_port = src_port
    out[24..28].copy_from_slice(&out_seq.to_be_bytes());
    out[28..32].copy_from_slice(&out_ack.to_be_bytes());
    out[32] = 0x50; // data offset = 5 (20 bytes)
    out[33] = out_flags;

    let mut psum: u32 = 0;
    for chunk in out[12..20].chunks_exact(2) {
        psum += u16::from_be_bytes([chunk[0], chunk[1]]) as u32;
    }
    psum += 6u32 + 20u32;
    let tcsum = internet_checksum(psum, &out[20..40]);
    out[36..38].copy_from_slice(&tcsum.to_be_bytes());
    Some(out)
}

fn build_ipv6_tcp_rst(pkt: &[u8]) -> Option<Vec<u8>> {
    if pkt.len() < 60 || pkt[6] != 6 {
        return None;
    }
    let payload_len = u16::from_be_bytes([pkt[4], pkt[5]]) as usize;
    if payload_len < 20 || 40 + payload_len > pkt.len() {
        return None;
    }
    let tcp = &pkt[40..40 + payload_len];
    let tcp_hdr_len = ((tcp[12] >> 4) as usize) * 4;
    if tcp_hdr_len < 20 || tcp_hdr_len > tcp.len() {
        return None;
    }
    let in_flags = tcp[13];
    if (in_flags & 0x04) != 0 {
        return None;
    }
    let in_seq = u32::from_be_bytes([tcp[4], tcp[5], tcp[6], tcp[7]]);
    let in_ack = u32::from_be_bytes([tcp[8], tcp[9], tcp[10], tcp[11]]);
    let seg_payload = (tcp.len() - tcp_hdr_len) as u32;
    let (out_seq, out_ack, out_flags) = tcp_rst_seq_ack_flags(in_seq, in_ack, in_flags, seg_payload);

    let mut out = vec![0u8; 60];
    out[0] = 0x60;
    out[4..6].copy_from_slice(&20u16.to_be_bytes());
    out[6] = 6; // TCP
    out[7] = 64;
    out[8..24].copy_from_slice(&pkt[24..40]); // swap src/dst
    out[24..40].copy_from_slice(&pkt[8..24]);

    out[40..42].copy_from_slice(&tcp[2..4]);
    out[42..44].copy_from_slice(&tcp[0..2]);
    out[44..48].copy_from_slice(&out_seq.to_be_bytes());
    out[48..52].copy_from_slice(&out_ack.to_be_bytes());
    out[52] = 0x50;
    out[53] = out_flags;

    let mut psum: u32 = 0;
    for chunk in out[8..40].chunks_exact(2) {
        psum += u16::from_be_bytes([chunk[0], chunk[1]]) as u32;
    }
    psum += 6u32 + 20u32;
    let tcsum = internet_checksum(psum, &out[40..60]);
    out[56..58].copy_from_slice(&tcsum.to_be_bytes());
    Some(out)
}

/// Build an immediate DNS SERVFAIL (RCODE = 2) reply when upstream DoH/DoT fails,
/// avoiding multi-second resolver stalls.
pub fn build_servfail_reply(dns_query: &[u8]) -> Option<Vec<u8>> {
    if dns_query.len() < 12 {
        return None;
    }
    let mut out = dns_query.to_vec();
    out[2] = (dns_query[2] & 0x01) | 0x80; // QR=1, preserve RD
    out[3] = 0x82; // RA=1, RCODE=2 (SERVFAIL)
    out[6..12].fill(0); // ANCOUNT=NSCOUNT=ARCOUNT=0
    Some(out)
}

/// Extract canonical cache key (lowercase QNAME + QTYPE + QCLASS + RD/EDNS flags) for single-question DNS queries.
pub fn extract_cache_key(dns_query: &[u8]) -> Option<Vec<u8>> {
    if dns_query.len() < 17 {
        return None;
    }
    let qdcount = u16::from_be_bytes([dns_query[4], dns_query[5]]);
    if qdcount != 1 {
        return None;
    }
    let mut pos = 12usize;
    let mut key = Vec::with_capacity(64);
    while pos < dns_query.len() {
        let len = dns_query[pos] as usize;
        pos += 1;
        if len == 0 {
            break;
        }
        if len > 63 || pos + len > dns_query.len() {
            return None;
        }
        key.push(len as u8);
        for &b in &dns_query[pos..pos + len] {
            key.push(b.to_ascii_lowercase());
        }
        pos += len;
    }
    if pos + 4 > dns_query.len() {
        return None;
    }
    key.extend_from_slice(&dns_query[pos..pos + 4]); // QTYPE + QCLASS
    key.push(dns_query[2] & 0x01); // RD flag
    key.push(if u16::from_be_bytes([dns_query[10], dns_query[11]]) > 0 { 1 } else { 0 }); // EDNS/OPT present
    Some(key)
}

/// Extract lowercase domain QNAME (e.g. `router.local`) so LAN/mDNS suffixes can be handled cleanly.
pub fn extract_qname_lower(dns_query: &[u8]) -> Option<String> {
    if dns_query.len() < 17 {
        return None;
    }
    let mut pos = 12usize;
    let mut labels = Vec::new();
    while pos < dns_query.len() {
        let len = dns_query[pos] as usize;
        pos += 1;
        if len == 0 {
            break;
        }
        if len > 63 || pos + len > dns_query.len() {
            return None;
        }
        if let Ok(s) = std::str::from_utf8(&dns_query[pos..pos + len]) {
            labels.push(s.to_ascii_lowercase());
        } else {
            return None;
        }
        pos += len;
    }
    if labels.is_empty() { None } else { Some(labels.join(".")) }
}

/// Rewrite DNS Transaction ID on a cloned cached response.
pub fn with_txid(cached: &[u8], query: &[u8]) -> Vec<u8> {
    let mut copy = cached.to_vec();
    if copy.len() >= 2 && query.len() >= 2 {
        copy[0] = query[0];
        copy[1] = query[1];
    }
    copy
}

/// Extract minimum Answer RR TTL (seconds) for caching.
/// Returns `None` if RCODE != 0, TC == 1 (truncated), or ANCOUNT == 0.
pub fn extract_cacheable_ttl_secs(dns_resp: &[u8]) -> Option<u32> {
    if dns_resp.len() < 12 {
        return None;
    }
    let tc = (dns_resp[2] & 0x02) != 0;
    let rcode = dns_resp[3] & 0x0F;
    if tc || rcode != 0 {
        return None;
    }
    let qdcount = u16::from_be_bytes([dns_resp[4], dns_resp[5]]) as usize;
    let ancount = u16::from_be_bytes([dns_resp[6], dns_resp[7]]) as usize;
    if ancount == 0 {
        return None;
    }
    let mut pos = 12usize;
    for _ in 0..qdcount {
        pos = skip_dns_name(dns_resp, pos)?;
        pos = pos.checked_add(4)?;
        if pos > dns_resp.len() {
            return None;
        }
    }
    let mut min_ttl = u32::MAX;
    for _ in 0..ancount {
        pos = skip_dns_name(dns_resp, pos)?;
        if pos + 10 > dns_resp.len() {
            return None;
        }
        let ttl = u32::from_be_bytes([dns_resp[pos + 4], dns_resp[pos + 5], dns_resp[pos + 6], dns_resp[pos + 7]]);
        let rdlen = u16::from_be_bytes([dns_resp[pos + 8], dns_resp[pos + 9]]) as usize;
        min_ttl = min_ttl.min(ttl);
        pos = pos.checked_add(10 + rdlen)?;
        if pos > dns_resp.len() {
            return None;
        }
    }
    Some(min_ttl.clamp(30, 3600))
}

fn skip_dns_name(buf: &[u8], mut pos: usize) -> Option<usize> {
    let mut jumps = 0;
    while pos < buf.len() && jumps < 64 {
        let len = buf[pos];
        if len == 0 {
            return Some(pos + 1);
        }
        if (len & 0xC0) == 0xC0 {
            return if pos + 2 <= buf.len() { Some(pos + 2) } else { None };
        }
        pos = pos.checked_add(1 + len as usize)?;
        jumps += 1;
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrips_ipv4_and_ipv6_dns_packets_and_servfail() {
        let mut dns = vec![
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            7, b'e', b'x', b'a', b'm', b'p', b'l', b'e', 3, b'c', b'o', b'm', 0,
            0x00, 0x01, 0x00, 0x01,
        ];
        // Build synthetic IPv6 query packet
        let q = ParsedDnsQuery {
            is_ipv6: true,
            src_ip: IpAddr::V6("fd00:7975:65::1".parse().unwrap()),
            dst_ip: IpAddr::V6("fd00:7975:65::2".parse().unwrap()),
            src_port: 54321,
            dst_port: 53,
            payload: dns.clone(),
        };
        let sf = build_servfail_reply(&dns).unwrap();
        assert_eq!(sf[3] & 0x0F, 2); // SERVFAIL

        let reply_pkt = build_tun_dns_reply(&q, &sf).unwrap();
        assert_eq!(reply_pkt[0] >> 4, 6);
        assert_eq!(reply_pkt[6], 17);
        assert!(extract_cache_key(&dns).is_some());

        // Add answer with TTL = 600s and verify real RR TTL extraction
        dns[2] = 0x81; dns[3] = 0x80; dns[7] = 1;
        dns.extend_from_slice(&[0xC0, 0x0C, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x02, 0x58, 0x00, 0x04, 93, 184, 216, 34]);
        assert_eq!(extract_cacheable_ttl_secs(&dns), Some(600));
        // TC=1 must NOT be cached!
        dns[2] |= 0x02;
        assert_eq!(extract_cacheable_ttl_secs(&dns), None);
    }

    #[test]
    fn builds_tcp_rst_ack_for_dot_probes_ipv4_and_ipv6() {
        // Synthetic IPv4 TCP SYN -> 10.215.173.2:853
        let mut syn4 = vec![0u8; 40];
        syn4[0] = 0x45;
        syn4[2..4].copy_from_slice(&40u16.to_be_bytes());
        syn4[9] = 6;
        syn4[12..16].copy_from_slice(&[10, 215, 173, 1]);
        syn4[16..20].copy_from_slice(&[10, 215, 173, 2]);
        syn4[20..22].copy_from_slice(&45000u16.to_be_bytes());
        syn4[22..24].copy_from_slice(&853u16.to_be_bytes());
        syn4[24..28].copy_from_slice(&1000u32.to_be_bytes());
        syn4[32] = 0x50;
        syn4[33] = 0x02; // SYN

        let rst4 = build_tun_tcp_rst_reply(&syn4).unwrap();
        assert_eq!(rst4[9], 6);
        assert_eq!(&rst4[12..16], &[10, 215, 173, 2]);
        assert_eq!(u16::from_be_bytes([rst4[20], rst4[21]]), 853);
        assert_eq!(u16::from_be_bytes([rst4[22], rst4[23]]), 45000);
        assert_eq!(u32::from_be_bytes([rst4[28], rst4[29], rst4[30], rst4[31]]), 1001);
        assert_eq!(rst4[33], 0x14); // RST | ACK
        assert!(build_tun_tcp_rst_reply(&rst4).is_none()); // Does not RST an RST

        // Synthetic IPv6 TCP SYN -> fd00:7975:65::2:853
        let mut syn6 = vec![0u8; 60];
        syn6[0] = 0x60;
        syn6[4..6].copy_from_slice(&20u16.to_be_bytes());
        syn6[6] = 6;
        syn6[8..24].copy_from_slice(&"fd00:7975:65::1".parse::<Ipv6Addr>().unwrap().octets());
        syn6[24..40].copy_from_slice(&"fd00:7975:65::2".parse::<Ipv6Addr>().unwrap().octets());
        syn6[40..42].copy_from_slice(&45001u16.to_be_bytes());
        syn6[42..44].copy_from_slice(&853u16.to_be_bytes());
        syn6[44..48].copy_from_slice(&2000u32.to_be_bytes());
        syn6[52] = 0x50;
        syn6[53] = 0x02;

        let rst6 = build_tun_tcp_rst_reply(&syn6).unwrap();
        assert_eq!(rst6[0] >> 4, 6);
        assert_eq!(u16::from_be_bytes([rst6[40], rst6[41]]), 853);
        assert_eq!(u32::from_be_bytes([rst6[48], rst6[49], rst6[50], rst6[51]]), 2001);
        assert_eq!(rst6[53], 0x14);
    }

    #[test]
    fn parses_ipv6_hop_by_hop_extension_header_dns() {
        let dns = vec![
            0xab, 0xcd, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            7, b'e', b'x', b'a', b'm', b'p', b'l', b'e', 3, b'o', b'r', b'g', 0,
            0x00, 0x01, 0x00, 0x01,
        ];
        let udp_len = (8 + dns.len()) as u16;
        let payload_len = 8u16 + udp_len; // 8-byte Hop-by-Hop + UDP + DNS
        let mut pkt = vec![0u8; 40 + payload_len as usize];
        pkt[0] = 0x60;
        pkt[4..6].copy_from_slice(&payload_len.to_be_bytes());
        pkt[6] = 0; // Hop-by-Hop Options
        pkt[7] = 64;
        pkt[8..24].copy_from_slice(&"fd00:7975:65::1".parse::<Ipv6Addr>().unwrap().octets());
        pkt[24..40].copy_from_slice(&"fd00:7975:65::2".parse::<Ipv6Addr>().unwrap().octets());
        // Hop-by-Hop extension header: next_hdr=17 (UDP), hdr_ext_len=0 -> 8 bytes total
        pkt[40] = 17;
        pkt[41] = 0;
        // UDP header at offset 48
        pkt[48..50].copy_from_slice(&55555u16.to_be_bytes());
        pkt[50..52].copy_from_slice(&53u16.to_be_bytes());
        pkt[52..54].copy_from_slice(&udp_len.to_be_bytes());
        pkt[56..].copy_from_slice(&dns);

        let parsed = parse_tun_dns_query(&pkt).expect("must skip IPv6 Hop-by-Hop extension header");
        assert!(parsed.is_ipv6);
        assert_eq!(parsed.src_port, 55555);
        assert_eq!(parsed.dst_port, 53);
        assert_eq!(parsed.payload, dns);
    }
}
