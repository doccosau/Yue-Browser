use rqrr::PreparedImage;

fn try_decode_grid<F>(w: usize, h: usize, pixel_fn: F) -> Option<String>
where
    F: FnMut(usize, usize) -> u8,
{
    let mut img = PreparedImage::prepare_from_greyscale(w, h, pixel_fn);
    for grid in img.detect_grids() {
        if let Ok((_meta, content)) = grid.decode() {
            let trimmed = content.trim();
            if !trimmed.is_empty() {
                return Some(trimmed.to_string());
            }
        }
    }
    None
}

/// Decode a QR code directly from a grayscale (Camera2 YUV_420_888 Y-plane or gallery bitmap luma) buffer.
/// Performs 3 passes:
/// 1. Direct luma decode (zero allocation)
/// 2. Dark-on-light with synthetic 12px white quiet-zone border (fixes cropped gallery screenshots!)
/// 3. Inverted luma decode (fixes light-on-dark QR codes displayed on dark-mode screens!)
pub fn decode_qr_luma(luma: &[u8], width: usize, height: usize, row_stride: usize) -> Option<String> {
    if width < 16 || height < 16 || row_stride < width {
        return None;
    }
    let required = (height - 1).checked_mul(row_stride)?.checked_add(width)?;
    if luma.len() < required {
        return None;
    }

    // Pass 1: standard dark-on-light
    if let Some(res) = try_decode_grid(width, height, |x, y| luma[y * row_stride + x]) {
        return Some(res);
    }

    // Pass 2: synthetic quiet zone border (handles tight gallery crops with 0px margin)
    let pad = 12usize;
    if width <= 1600 && height <= 1600 {
        if let Some(res) = try_decode_grid(width + pad * 2, height + pad * 2, |x, y| {
            if x < pad || y < pad || x >= width + pad || y >= height + pad {
                255
            } else {
                luma[(y - pad) * row_stride + (x - pad)]
            }
        }) {
            return Some(res);
        }
    }

    // Pass 3: inverted polarity (white modules on dark background)
    try_decode_grid(width, height, |x, y| 255u8.saturating_sub(luma[y * row_stride + x]))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rejects_invalid_dimensions_without_panicking() {
        assert_eq!(decode_qr_luma(&[], 0, 0, 0), None);
        assert_eq!(decode_qr_luma(&[0u8; 10], 100, 100, 100), None);
        assert_eq!(decode_qr_luma(&[255u8; 64 * 64], 64, 64, 64), None);
    }
}
