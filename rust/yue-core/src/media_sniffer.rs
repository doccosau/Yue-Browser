use url::Url;

pub const CAT_NONE: u8 = 0;
pub const CAT_VIDEO: u8 = 1;
pub const CAT_AUDIO: u8 = 2;
pub const CAT_IMAGE: u8 = 3;
pub const CAT_OTHER: u8 = 4;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SniffResult {
    pub category: u8,
    pub badge: &'static str,
    pub priority: u8,
    pub filename: String,
}

fn is_mse_or_segment_junk(lower_url: &str, path_lower: &str) -> bool {
    if path_lower.ends_with(".ts")
        || path_lower.ends_with(".m4s")
        || path_lower.ends_with(".m4f")
        || path_lower.ends_with(".cmfv")
        || path_lower.ends_with(".cmfa")
        || path_lower.ends_with(".js")
        || path_lower.ends_with(".css")
        || path_lower.ends_with(".woff")
        || path_lower.ends_with(".woff2")
        || path_lower.ends_with(".ttf")
        || path_lower.ends_with(".otf")
        || path_lower.ends_with(".ico")
    {
        return true;
    }
    if lower_url.contains("&range=")
        || lower_url.contains("?range=")
        || lower_url.contains("/range/")
        || lower_url.contains("&bytestart=")
        || lower_url.contains("?bytestart=")
    {
        return true;
    }
    if lower_url.contains("googlevideo.com/videoplayback")
        && (lower_url.contains("ump=1")
            || lower_url.contains("sabr=1")
            || lower_url.contains("aitags=")
            || lower_url.contains("rn="))
    {
        return true;
    }
    false
}

fn is_tracking_pixel(lower_url: &str, path_lower: &str) -> bool {
    path_lower.contains("/pixel")
        || path_lower.contains("/beacon")
        || path_lower.contains("/collect")
        || path_lower.contains("1x1")
        || path_lower.contains("spacer.gif")
        || path_lower.contains("blank.gif")
        || lower_url.contains("google-analytics.com/")
        || lower_url.contains("doubleclick.net/")
        || lower_url.contains("facebook.com/tr")
}

pub fn suggest_filename(url_str: &str, fallback_ext: &str) -> String {
    let raw_seg = Url::parse(url_str)
        .ok()
        .and_then(|u| {
            u.path_segments()
                .and_then(|mut s| s.rfind(|seg| !seg.is_empty()).map(str::to_string))
        })
        .unwrap_or_default();

    let mut clean: String = raw_seg
        .chars()
        .map(|c| match c {
            '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|' => '_',
            c if c.is_control() => '_',
            c => c,
        })
        .collect();

    while clean.contains("..") {
        clean = clean.replace("..", "_");
    }
    clean = clean.trim_matches(|c| c == '.' || c == '_' || c == ' ').to_string();

    if clean.is_empty() || clean.len() < 2 {
        return format!("yue_media.{fallback_ext}");
    }
    if clean.len() > 80 {
        clean.truncate(80);
    }
    if !clean.contains('.') && !fallback_ext.is_empty() {
        format!("{clean}.{fallback_ext}")
    } else {
        clean
    }
}

/// Classify a network or DOM media resource into Via-style multi-media categories.
pub fn classify_resource(
    url_str: &str,
    sec_fetch_dest: &str,
    accept_header: &str,
    content_type: &str,
    confirmed_hls: bool,
) -> Option<SniffResult> {
    let trimmed = url_str.trim();
    let parsed = Url::parse(trimmed).ok()?;
    if !matches!(parsed.scheme(), "http" | "https") {
        return None;
    }
    let lower_url = trimmed.to_ascii_lowercase();
    let path_lower = parsed.path().to_ascii_lowercase();

    if is_mse_or_segment_junk(&lower_url, &path_lower) {
        return None;
    }

    if confirmed_hls {
        return Some(SniffResult {
            category: CAT_VIDEO,
            badge: "HLS",
            priority: 5,
            filename: suggest_filename(trimmed, "mp4"),
        });
    }

    let dest = sec_fetch_dest.trim().to_ascii_lowercase();
    let accept = accept_header.trim().to_ascii_lowercase();
    let ctype = content_type.trim().to_ascii_lowercase();

    // 1. Explicit Video & Streaming Manifests
    if path_lower.ends_with(".m3u8")
        || lower_url.contains("format=m3u8")
        || ctype.contains("application/vnd.apple.mpegurl")
        || ctype.contains("application/x-mpegurl")
        || (lower_url.contains("/hls/")
            && (path_lower.ends_with(".txt")
                || path_lower.contains("master")
                || path_lower.contains("playlist")
                || path_lower.contains("index")))
    {
        return Some(SniffResult {
            category: CAT_VIDEO,
            badge: "HLS",
            priority: 4,
            filename: suggest_filename(trimmed, "mp4"),
        });
    }
    if path_lower.ends_with(".mpd") || ctype.contains("application/dash+xml") {
        return Some(SniffResult {
            category: CAT_VIDEO,
            badge: "DASH",
            priority: 3,
            filename: suggest_filename(trimmed, "mpd"),
        });
    }
    for (ext, badge) in [
        (".mp4", "MP4"),
        (".webm", "WEBM"),
        (".mkv", "MKV"),
        (".m4v", "MP4"),
        (".mov", "MOV"),
        (".3gp", "3GP"),
    ] {
        if path_lower.ends_with(ext) {
            return Some(SniffResult {
                category: CAT_VIDEO,
                badge,
                priority: 5,
                filename: suggest_filename(trimmed, &ext[1..]),
            });
        }
    }
    if dest == "video"
        || ctype.starts_with("video/")
        || accept.starts_with("video/")
        || lower_url.contains("mime=video/")
        || lower_url.contains("mime_type=video_")
    {
        return Some(SniffResult {
            category: CAT_VIDEO,
            badge: "VIDEO",
            priority: 3,
            filename: suggest_filename(trimmed, "mp4"),
        });
    }

    // 2. Audio streams & files
    for (ext, badge) in [
        (".mp3", "MP3"),
        (".m4a", "M4A"),
        (".aac", "AAC"),
        (".ogg", "OGG"),
        (".opus", "OPUS"),
        (".flac", "FLAC"),
        (".wav", "WAV"),
    ] {
        if path_lower.ends_with(ext) {
            return Some(SniffResult {
                category: CAT_AUDIO,
                badge,
                priority: 4,
                filename: suggest_filename(trimmed, &ext[1..]),
            });
        }
    }
    if dest == "audio" || ctype.starts_with("audio/") || accept.starts_with("audio/") {
        return Some(SniffResult {
            category: CAT_AUDIO,
            badge: "AUDIO",
            priority: 3,
            filename: suggest_filename(trimmed, "m4a"),
        });
    }

    // 3. Subtitles & Documents
    for (ext, badge) in [
        (".vtt", "VTT"),
        (".srt", "SRT"),
        (".ass", "ASS"),
        (".pdf", "PDF"),
    ] {
        if path_lower.ends_with(ext) {
            return Some(SniffResult {
                category: CAT_OTHER,
                badge,
                priority: 2,
                filename: suggest_filename(trimmed, &ext[1..]),
            });
        }
    }
    if ctype.contains("text/vtt") || ctype.contains("application/pdf") {
        let is_pdf = ctype.contains("pdf");
        return Some(SniffResult {
            category: CAT_OTHER,
            badge: if is_pdf { "PDF" } else { "VTT" },
            priority: 2,
            filename: suggest_filename(trimmed, if is_pdf { "pdf" } else { "vtt" }),
        });
    }

    // 4. Images (excluding tracking pixels)
    if !is_tracking_pixel(&lower_url, &path_lower) {
        for (ext, badge) in [
            (".jpg", "JPG"),
            (".jpeg", "JPG"),
            (".png", "PNG"),
            (".webp", "WEBP"),
            (".gif", "GIF"),
            (".avif", "AVIF"),
            (".svg", "SVG"),
        ] {
            if path_lower.ends_with(ext) {
                return Some(SniffResult {
                    category: CAT_IMAGE,
                    badge,
                    priority: 2,
                    filename: suggest_filename(trimmed, &ext[1..]),
                });
            }
        }
        if dest == "image" || ctype.starts_with("image/") {
            return Some(SniffResult {
                category: CAT_IMAGE,
                badge: "IMG",
                priority: 1,
                filename: suggest_filename(trimmed, "jpg"),
            });
        }
    }

    None
}

pub fn classify_to_tsv(
    url_str: &str,
    sec_fetch_dest: &str,
    accept_header: &str,
    content_type: &str,
    confirmed_hls: bool,
) -> String {
    match classify_resource(url_str, sec_fetch_dest, accept_header, content_type, confirmed_hls) {
        Some(r) => format!("{}\t{}\t{}\t{}", r.category, r.badge, r.priority, r.filename),
        None => String::new(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn classifies_video_hls_audio_image_subtitle() {
        let v = classify_resource("https://cdn.example.com/movie/ep1.mp4?token=1", "", "", "", false).unwrap();
        assert_eq!((v.category, v.badge), (CAT_VIDEO, "MP4"));

        let hls = classify_resource("https://cdn.example.com/api/stream.txt?id=9", "", "", "", true).unwrap();
        assert_eq!((hls.category, hls.badge), (CAT_VIDEO, "HLS"));

        let cdn_vid = classify_resource("https://cdn.example.com/v/998811", "video", "", "", false).unwrap();
        assert_eq!((cdn_vid.category, cdn_vid.badge), (CAT_VIDEO, "VIDEO"));

        let aud = classify_resource("https://music.example.com/tracks/song.mp3", "", "", "", false).unwrap();
        assert_eq!((aud.category, aud.badge), (CAT_AUDIO, "MP3"));

        let img = classify_resource("https://img.example.com/gallery/photo.webp", "image", "", "", false).unwrap();
        assert_eq!((img.category, img.badge), (CAT_IMAGE, "WEBP"));

        let sub = classify_resource("https://sub.example.com/vi.vtt", "", "", "", false).unwrap();
        assert_eq!((sub.category, sub.badge), (CAT_OTHER, "VTT"));
    }

    #[test]
    fn rejects_mse_segments_and_tracking_pixels() {
        assert!(classify_resource("https://cdn.example.com/seg_001.ts", "", "", "", false).is_none());
        assert!(classify_resource("https://cdn.example.com/init.m4s", "", "", "", false).is_none());
        assert!(classify_resource("https://cdn.example.com/video.mp4?range=0-65535", "video", "", "", false).is_none());
        assert!(classify_resource("https://www.google-analytics.com/collect?v=1", "image", "", "", false).is_none());
        assert!(classify_resource("https://cdn.example.com/1x1.gif", "image", "", "", false).is_none());
    }

    #[test]
    fn sanitizes_path_traversal_in_filenames() {
        let name = suggest_filename("https://example.com/..%2F..%2Fevil/../../../a:b?x=1", "mp4");
        assert!(!name.contains(".."));
        assert!(!name.contains('/'));
        assert!(!name.contains('\\'));
    }
}
