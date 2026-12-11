use url::Url;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HlsSegment {
    pub url: String,
    pub byte_range: Option<(u64, u64)>, // (offset, length)
    pub map_url: Option<String>,
    pub key_uri: Option<String>,
    pub key_iv: Option<[u8; 16]>,
    pub media_seq: u64,
}

#[derive(Debug, Clone)]
pub struct ParsedMediaPlaylist {
    pub segments: Vec<HlsSegment>,
    pub is_fmp4: bool,
    pub is_live: bool,
    pub has_unsupported_drm: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MasterSelection {
    pub video_url: String,
    pub audio_url: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MasterVariant {
    pub label: String,
    pub bandwidth: u64,
    pub video_url: String,
    pub audio_url: Option<String>,
}

/// Tokenize an HLS attribute list (`KEY=VALUE,KEY2="VAL,2"`) with exact key boundaries
/// (never confuses `AVERAGE-BANDWIDTH` with `BANDWIDTH`!).
pub fn parse_attr_list(attr_str: &str) -> Vec<(String, String)> {
    let mut out = Vec::new();
    let bytes = attr_str.as_bytes();
    let mut i = 0;
    while i < bytes.len() {
        while i < bytes.len() && (bytes[i] == b' ' || bytes[i] == b',') {
            i += 1;
        }
        let k_start = i;
        while i < bytes.len() && bytes[i] != b'=' && bytes[i] != b',' {
            i += 1;
        }
        if i >= bytes.len() || bytes[i] != b'=' {
            break;
        }
        let key = attr_str[k_start..i].trim().to_ascii_uppercase();
        i += 1; // skip '='
        let val = if i < bytes.len() && bytes[i] == b'"' {
            i += 1;
            let v_start = i;
            while i < bytes.len() && bytes[i] != b'"' {
                i += 1;
            }
            let s = attr_str[v_start..i].to_string();
            if i < bytes.len() {
                i += 1;
            }
            s
        } else {
            let v_start = i;
            while i < bytes.len() && bytes[i] != b',' {
                i += 1;
            }
            attr_str[v_start..i].trim().to_string()
        };
        out.push((key, val));
    }
    out
}

fn find_attr<'a>(attrs: &'a [(String, String)], key: &str) -> Option<&'a str> {
    attrs.iter().find(|(k, _)| k == key).map(|(_, v)| v.as_str())
}

pub fn resolve_uri(base_url: &str, relative: &str) -> Option<String> {
    let base = Url::parse(base_url).ok()?;
    let joined = base.join(relative.trim()).ok()?;
    if matches!(joined.scheme(), "http" | "https") {
        Some(joined.into())
    } else {
        None
    }
}

/// Parse all variants in a master playlist ordered highest bandwidth -> lowest (used by quality picker & auto selector).
pub fn parse_master_variants(master_text: &str, base_url: &str) -> Vec<MasterVariant> {
    if !master_text.contains("#EXT-X-STREAM-INF") {
        return Vec::new();
    }
    let mut audio_groups: Vec<(String, bool, String)> = Vec::new(); // (group_id, is_default, uri)
    let mut raw_variants: Vec<(u64, String, String, Option<String>)> = Vec::new();

    let lines: Vec<&str> = master_text.lines().map(str::trim).collect();
    let mut i = 0;
    while i < lines.len() {
        let line = lines[i];
        if let Some(rest) = line.strip_prefix("#EXT-X-MEDIA:") {
            let attrs = parse_attr_list(rest);
            if find_attr(&attrs, "TYPE") == Some("AUDIO") {
                if let (Some(gid), Some(uri)) = (find_attr(&attrs, "GROUP-ID"), find_attr(&attrs, "URI")) {
                    let is_def = find_attr(&attrs, "DEFAULT") == Some("YES");
                    if let Some(resolved) = resolve_uri(base_url, uri) {
                        audio_groups.push((gid.to_string(), is_def, resolved));
                    }
                }
            }
        } else if let Some(rest) = line.strip_prefix("#EXT-X-STREAM-INF:") {
            let attrs = parse_attr_list(rest);
            let bw = find_attr(&attrs, "BANDWIDTH")
                .and_then(|v| v.parse::<u64>().ok())
                .or_else(|| find_attr(&attrs, "AVERAGE-BANDWIDTH").and_then(|v| v.parse::<u64>().ok()))
                .unwrap_or(0);
            let res_str = find_attr(&attrs, "RESOLUTION").unwrap_or("");
            let label = format_variant_label(res_str, bw);
            let audio_gid = find_attr(&attrs, "AUDIO").map(str::to_string);
            let mut j = i + 1;
            while j < lines.len() && (lines[j].is_empty() || lines[j].starts_with('#')) {
                j += 1;
            }
            if j < lines.len() {
                if let Some(resolved) = resolve_uri(base_url, lines[j]) {
                    raw_variants.push((bw, label, resolved, audio_gid));
                }
            }
            i = j;
        }
        i += 1;
    }

    raw_variants.sort_by(|a, b| b.0.cmp(&a.0));
    let mut out = Vec::new();
    let mut seen: Vec<(String, Option<String>)> = Vec::new();
    for (bw, label, video_url, audio_gid) in raw_variants {
        let audio_url = audio_gid.and_then(|gid| {
            audio_groups
                .iter()
                .find(|(g, def, _)| g == &gid && *def)
                .or_else(|| audio_groups.iter().find(|(g, _, _)| g == &gid))
                .map(|(_, _, u)| u.clone())
        });
        let key = (video_url.clone(), audio_url.clone());
        if !seen.contains(&key) {
            seen.push(key);
            out.push(MasterVariant {
                label,
                bandwidth: bw,
                video_url,
                audio_url,
            });
        }
    }
    out
}

fn format_variant_label(res: &str, bw: u64) -> String {
    if let Some((_, h_str)) = res.split_once('x') {
        if let Ok(h) = h_str.trim().parse::<u32>() {
            return format!("{h}p");
        }
    }
    if bw >= 1_000_000 {
        format!("{:.1} Mbps", bw as f64 / 1_000_000.0)
    } else if bw > 0 {
        format!("{} kbps", bw / 1000)
    } else {
        "Video".to_string()
    }
}

/// Select the highest-bandwidth video variant AND its matching `#EXT-X-MEDIA:TYPE=AUDIO` rendition (if demuxed).
pub fn select_best_variant(master_text: &str, base_url: &str) -> Option<MasterSelection> {
    parse_master_variants(master_text, base_url).into_iter().next().map(|v| MasterSelection {
        video_url: v.video_url,
        audio_url: v.audio_url,
    })
}

pub fn parse_media_playlist(text: &str, base_url: &str) -> ParsedMediaPlaylist {
    let mut seq: u64 = 0;
    let mut cur_map: Option<String> = None;
    let mut cur_key_uri: Option<String> = None;
    let mut cur_key_iv: Option<[u8; 16]> = None;
    let mut cur_byte_range: Option<(u64, u64)> = None;
    let mut last_range_end: u64 = 0;
    let mut has_endlist = false;
    let mut has_unsupported_drm = false;
    let mut is_fmp4 = false;
    let mut segments = Vec::new();

    for raw in text.lines() {
        let line = raw.trim();
        if line.is_empty() {
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXT-X-MEDIA-SEQUENCE:") {
            seq = rest.trim().parse::<u64>().unwrap_or(0);
        } else if line == "#EXT-X-ENDLIST" {
            has_endlist = true;
        } else if let Some(rest) = line.strip_prefix("#EXT-X-MAP:") {
            let attrs = parse_attr_list(rest);
            if let Some(uri) = find_attr(&attrs, "URI") {
                cur_map = resolve_uri(base_url, uri);
                is_fmp4 = true;
            }
        } else if let Some(rest) = line.strip_prefix("#EXT-X-KEY:") {
            let attrs = parse_attr_list(rest);
            match find_attr(&attrs, "METHOD").unwrap_or("NONE") {
                "NONE" => {
                    cur_key_uri = None;
                    cur_key_iv = None;
                }
                "AES-128" => {
                    cur_key_uri = find_attr(&attrs, "URI").and_then(|u| resolve_uri(base_url, u));
                    cur_key_iv = find_attr(&attrs, "IV").and_then(parse_hex_iv);
                }
                _ => {
                    has_unsupported_drm = true;
                }
            }
        } else if let Some(rest) = line.strip_prefix("#EXT-X-BYTERANGE:") {
            let parts: Vec<&str> = rest.trim().split('@').collect();
            if let Ok(len) = parts[0].parse::<u64>() {
                let offset = if parts.len() > 1 {
                    parts[1].parse::<u64>().unwrap_or(last_range_end)
                } else {
                    last_range_end
                };
                cur_byte_range = Some((offset, len));
                last_range_end = offset + len;
            }
        } else if !line.starts_with('#') {
            if segments.len() >= 3000 {
                break;
            }
            if let Some(seg_url) = resolve_uri(base_url, line) {
                segments.push(HlsSegment {
                    url: seg_url,
                    byte_range: cur_byte_range.take(),
                    map_url: cur_map.clone(),
                    key_uri: cur_key_uri.clone(),
                    key_iv: cur_key_iv,
                    media_seq: seq,
                });
                seq += 1;
            }
        }
    }

    ParsedMediaPlaylist {
        segments,
        is_fmp4,
        is_live: !has_endlist,
        has_unsupported_drm,
    }
}

fn parse_hex_iv(raw: &str) -> Option<[u8; 16]> {
    let hex = raw.trim().strip_prefix("0x").or_else(|| raw.trim().strip_prefix("0X")).unwrap_or(raw.trim());
    if hex.len() != 32 {
        return None;
    }
    let mut out = [0u8; 16];
    for i in 0..16 {
        out[i] = u8::from_str_radix(&hex[i * 2..i * 2 + 2], 16).ok()?;
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn distinguishes_bandwidth_from_average_bandwidth_and_picks_audio() {
        let master = "\
#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"VN\",DEFAULT=YES,URI=\"audio/high.m3u8\"
#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=5000000,BANDWIDTH=1200000,AUDIO=\"aud\"
low.m3u8
#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=2800000,BANDWIDTH=3500000,AUDIO=\"aud\"
high.m3u8
";
        let sel = select_best_variant(master, "https://cdn.example.com/v/master.m3u8").unwrap();
        assert_eq!(sel.video_url, "https://cdn.example.com/v/high.m3u8");
        assert_eq!(sel.audio_url.as_deref(), Some("https://cdn.example.com/v/audio/high.m3u8"));
    }

    #[test]
    fn parses_byterange_aes128_and_fmp4_map() {
        let media = "\
#EXTM3U
#EXT-X-MEDIA-SEQUENCE:10
#EXT-X-MAP:URI=\"init.mp4\"
#EXT-X-KEY:METHOD=AES-128,URI=\"https://keys.example.com/k.bin\"
#EXT-X-BYTERANGE:1024@0
seg.m4s
#EXT-X-BYTERANGE:2048
seg.m4s
#EXT-X-ENDLIST
";
        let parsed = parse_media_playlist(media, "https://cdn.example.com/v/high.m3u8");
        assert!(parsed.is_fmp4);
        assert!(!parsed.is_live);
        assert_eq!(parsed.segments.len(), 2);
        assert_eq!(parsed.segments[0].byte_range, Some((0, 1024)));
        assert_eq!(parsed.segments[1].byte_range, Some((1024, 2048)));
        assert_eq!(parsed.segments[0].media_seq, 10);
        assert_eq!(parsed.segments[1].media_seq, 11);
    }
}
