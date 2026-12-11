pub mod adblock_engine;
pub mod dns_vpn;
pub mod hls;
pub mod media_sniffer;
pub mod qr_scanner;
pub mod scriptlets;
pub mod url_engine;
pub mod userscripts;

use jni::objects::{GlobalRef, JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

fn read_jstring(env: &mut JNIEnv, s: JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(&s)
        .map(|js| js.into())
        .unwrap_or_default()
}

fn to_jstring<'a>(env: &mut JNIEnv<'a>, val: &str) -> JString<'a> {
    env.new_string(val).unwrap_or_default()
}

fn safe_string<'a, F>(env: &mut JNIEnv<'a>, fallback: &str, f: F) -> JString<'a>
where
    F: FnOnce(&mut JNIEnv<'a>) -> String,
{
    let result = catch_unwind(AssertUnwindSafe(|| f(env)));
    match result {
        Ok(val) => to_jstring(env, &val),
        Err(_) => to_jstring(env, fallback),
    }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeCoreVersion<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JString<'a> {
    to_jstring(&mut env, concat!("yue-core/", env!("CARGO_PKG_VERSION")))
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeClassifyInput<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
    search_template: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "yue://newtab", |e| {
        let r = read_jstring(e, raw);
        let tpl = read_jstring(e, search_template);
        url_engine::classify_input(&r, &tpl)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeExtractHost<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        url_engine::extract_host(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeExtractOrigin<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        url_engine::extract_origin(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeExtractRegistrableDomain<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        url_engine::extract_registrable_domain(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeIsLoopbackOrPrivate<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> jboolean {
    let ok = catch_unwind(AssertUnwindSafe(|| {
        let r = read_jstring(&mut env, raw);
        url_engine::is_loopback_or_private(&r)
    }))
    .unwrap_or(false);
    if ok { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeStripTrackingParams<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        url_engine::strip_tracking_params(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeExtractIntentFallbackUrl<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    intent_uri: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, intent_uri);
        url_engine::extract_intent_fallback_url(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeSanitizeQrPayload<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "TEXT\n", |e| {
        let r = read_jstring(e, raw);
        url_engine::sanitize_qr_payload(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeFormatDisplayHost<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    raw: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let r = read_jstring(e, raw);
        url_engine::format_display_host(&r)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDecodeQrLuma<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    luma_arr: JByteArray<'a>,
    width: jint,
    height: jint,
    row_stride: jint,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        if luma_arr.is_null() || width <= 0 || height <= 0 || row_stride < width {
            return String::new();
        }
        let Ok(bytes) = e.convert_byte_array(&luma_arr) else {
            return String::new();
        };
        qr_scanner::decode_qr_luma(&bytes, width as usize, height as usize, row_stride as usize)
            .unwrap_or_default()
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeClassifyMediaResource<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    url_str: JString<'a>,
    sec_fetch_dest: JString<'a>,
    accept_header: JString<'a>,
    content_type: JString<'a>,
    confirmed_hls: jboolean,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let u = read_jstring(e, url_str);
        let d = read_jstring(e, sec_fetch_dest);
        let a = read_jstring(e, accept_header);
        let c = read_jstring(e, content_type);
        media_sniffer::classify_to_tsv(&u, &d, &a, &c, confirmed_hls != 0)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockLoadSnapshot<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
    data: JByteArray<'a>,
) -> jboolean {
    let ok = catch_unwind(AssertUnwindSafe(|| {
        if data.is_null() {
            return false;
        }
        let Ok(bytes) = env.convert_byte_array(&data) else {
            return false;
        };
        adblock_engine::load_snapshot(&bytes)
    }))
    .unwrap_or(false);
    if ok { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockCompileRules<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    rules_text: JString<'a>,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        let txt = read_jstring(&mut env, rules_text);
        adblock_engine::compile_and_load_rules(&txt) as jint
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockCompileCustomRules<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    rules_text: JString<'a>,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        let txt = read_jstring(&mut env, rules_text);
        adblock_engine::compile_and_load_custom_rules(&txt) as jint
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockCompileFilterSets<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    trusted_text: JString<'a>,
    untrusted_text: JString<'a>,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        let tr = read_jstring(&mut env, trusted_text);
        let un = read_jstring(&mut env, untrusted_text);
        adblock_engine::compile_and_load_filter_sets(&tr, &un) as jint
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockSerializeSnapshot<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JByteArray<'a> {
    let bytes = catch_unwind(AssertUnwindSafe(adblock_engine::serialize_snapshot)).unwrap_or_default();
    env.byte_array_from_slice(&bytes).unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockCheckRequest<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    url: JString<'a>,
    source_url: JString<'a>,
    request_type: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let u = read_jstring(e, url);
        let s = read_jstring(e, source_url);
        let t = read_jstring(e, request_type);
        adblock_engine::check_request(&u, &s, &t)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockGetCosmeticCss<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    page_url: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let u = read_jstring(e, page_url);
        adblock_engine::get_cosmetic_css(&u)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockGetScriptlets<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    page_url: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let u = read_jstring(e, page_url);
        adblock_engine::get_cosmetic_scriptlets(&u)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockGetCosmeticBundle<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    page_url: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let u = read_jstring(e, page_url);
        adblock_engine::get_cosmetic_bundle_json(&u)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeAdblockCountValidRules<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    rules_text: JString<'a>,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| {
        let txt = read_jstring(&mut env, rules_text);
        adblock_engine::count_valid_rules(&txt) as jint
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsStartTunnel<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    tun_fd: jint,
    provider: JString<'a>,
    custom_url: JString<'a>,
    vpn_service_obj: JObject<'a>,
) -> jboolean {
    let ok = catch_unwind(AssertUnwindSafe(|| {
        let prov = read_jstring(&mut env, provider);
        let cust = read_jstring(&mut env, custom_url);
        let Ok(jvm) = env.get_java_vm() else { return false };
        let Ok(vpn_ref): Result<GlobalRef, _> = env.new_global_ref(vpn_service_obj) else {
            return false;
        };
        dns_vpn::start_tunnel(tun_fd, &prov, &cust, move |raw_fd: i32| {
            let Ok(mut e) = jvm.attach_current_thread() else {
                return false;
            };
            e.call_method(vpn_ref.as_obj(), "protect", "(I)Z", &[JValue::Int(raw_fd)])
                .and_then(|v| v.z())
                .unwrap_or(false)
        })
    }))
    .unwrap_or(false);
    if ok { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsStopTunnel<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
) {
    let _ = catch_unwind(AssertUnwindSafe(dns_vpn::stop_tunnel));
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsIsTunnelRunning<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> jboolean {
    let active = catch_unwind(AssertUnwindSafe(dns_vpn::is_tunnel_running)).unwrap_or(false);
    if active { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsNotifyNetworkChanged<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
) {
    let _ = catch_unwind(AssertUnwindSafe(dns_vpn::notify_network_changed));
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsGetStats<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JString<'a> {
    safe_string(&mut env, "0\t0", |_| {
        let (ok, fail) = dns_vpn::get_stats();
        format!("{ok}\t{fail}")
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeDnsTestProvider<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    provider: JString<'a>,
    custom_url: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "ERR", |e| {
        let prov = read_jstring(e, provider);
        let cust = read_jstring(e, custom_url);
        match dns_vpn::test_provider(&prov, &cust) {
            Ok(ms) => format!("OK\t{ms}"),
            Err(_) => "ERR".to_string(),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeHlsDownloadToFd<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    task_id: jlong,
    playlist_url: JString<'a>,
    referer_url: JString<'a>,
    cookie: JString<'a>,
    user_agent: JString<'a>,
    out_fd: jint,
    progress_cb: JObject<'a>,
) -> JString<'a> {
    safe_string(&mut env, "ERR\tUnexpected panic", |e| {
        let pl = read_jstring(e, playlist_url);
        let rf = read_jstring(e, referer_url);
        let ck = read_jstring(e, cookie);
        let ua = read_jstring(e, user_agent);
        let jvm = e.get_java_vm().ok();
        let cb_ref = if !progress_cb.is_null() {
            e.new_global_ref(progress_cb).ok()
        } else {
            None
        };
        let res = hls::download_hls_to_fd(task_id, &pl, &rf, &ck, &ua, out_fd, |pct, bytes| {
            if let (Some(ref vm), Some(ref gcb)) = (&jvm, &cb_ref) {
                if let Ok(mut je) = vm.attach_current_thread() {
                    let _ = je.call_method(
                        gcb.as_obj(),
                        "onProgress",
                        "(IJ)V",
                        &[JValue::Int(pct as i32), JValue::Long(bytes as i64)],
                    );
                }
            }
        });
        match res {
            Ok((total_bytes, is_fmp4)) => format!("OK\t{total_bytes}\t{}", if is_fmp4 { 1 } else { 0 }),
            Err(msg) => format!("ERR\t{msg}"),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeHlsInspectMaster<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    playlist_url: JString<'a>,
    referer_url: JString<'a>,
    cookie: JString<'a>,
    user_agent: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "SINGLE", |e| {
        let pl = read_jstring(e, playlist_url);
        let rf = read_jstring(e, referer_url);
        let ck = read_jstring(e, cookie);
        let ua = read_jstring(e, user_agent);
        hls::inspect_master_tsv(&pl, &rf, &ck, &ua)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeHlsCancel<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
    task_id: jlong,
) {
    let _ = catch_unwind(AssertUnwindSafe(|| hls::cancel_task(task_id)));
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeUserscriptParseMeta<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    script_text: JString<'a>,
) -> JString<'a> {
    safe_string(&mut env, "", |e| {
        let code = read_jstring(e, script_text);
        userscripts::parse_metadata_tsv(&code)
    })
}

#[no_mangle]
pub extern "system" fn Java_vn_tp_yue_nativecore_YueNative_nativeUserscriptMatchUrl<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    url_str: JString<'a>,
    match_lines: JString<'a>,
    include_lines: JString<'a>,
    exclude_lines: JString<'a>,
) -> jboolean {
    let ok = catch_unwind(AssertUnwindSafe(|| {
        let u = read_jstring(&mut env, url_str);
        let m = read_jstring(&mut env, match_lines);
        let i = read_jstring(&mut env, include_lines);
        let ex = read_jstring(&mut env, exclude_lines);
        userscripts::url_matches_script(&u, &m, &i, &ex)
    }))
    .unwrap_or(false);
    if ok { 1 } else { 0 }
}
