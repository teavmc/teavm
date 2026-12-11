//! A video player's colour conversion in Rust, for the audit: BT.709 limited-range YUV 4:2:0 to BGRA, fixed point,
//! for a crop window of columns over a band of rows. The C entry point turns the pointers into slices once a row,
//! so the loop itself is safe Rust with bounds checks.

use std::slice;

#[no_mangle]
pub unsafe extern "C" fn yuv_kernel_rust(y: *const u8, u: *const u8, v: *const u8, y_stride: i32, uv_stride: i32,
        crop_x: i32, crop_w: i32, row0: i32, row1: i32, out: *mut u32) {
    let w = crop_w as usize;
    for row in row0..row1 {
        let y_row = slice::from_raw_parts(y.add((row * y_stride + crop_x) as usize), w);
        let uv_offset = ((row >> 1) * uv_stride + (crop_x >> 1)) as usize;
        let u_row = slice::from_raw_parts(u.add(uv_offset), (w + 1) / 2);
        let v_row = slice::from_raw_parts(v.add(uv_offset), (w + 1) / 2);
        let out_row = slice::from_raw_parts_mut(out.add((row * crop_w) as usize), w);
        convert_row(y_row, u_row, v_row, out_row);
    }
}

fn convert_row(y: &[u8], u: &[u8], v: &[u8], out: &mut [u32]) {
    for x in 0..out.len() {
        let c = (y[x] as i32 - 16) * 298;
        let d = u[x >> 1] as i32 - 128;
        let e = v[x >> 1] as i32 - 128;
        let r = ((c + 459 * e + 128) >> 8).clamp(0, 255) as u32;
        let g = ((c - 55 * d - 136 * e + 128) >> 8).clamp(0, 255) as u32;
        let b = ((c + 541 * d + 128) >> 8).clamp(0, 255) as u32;
        out[x] = 0xFF00_0000 | r << 16 | g << 8 | b;
    }
}

/// The same conversion over pixel pairs (one U and one V sample serve two pixels), so every index is linear in the
/// loop counter and the compiler can vectorize it. crop_w must be even.
#[no_mangle]
pub unsafe extern "C" fn yuv_kernel_rust_pairs(y: *const u8, u: *const u8, v: *const u8, y_stride: i32,
        uv_stride: i32, crop_x: i32, crop_w: i32, row0: i32, row1: i32, out: *mut u32) {
    let w = crop_w as usize;
    for row in row0..row1 {
        let y_row = slice::from_raw_parts(y.add((row * y_stride + crop_x) as usize), w);
        let uv_offset = ((row >> 1) * uv_stride + (crop_x >> 1)) as usize;
        let u_row = slice::from_raw_parts(u.add(uv_offset), w / 2);
        let v_row = slice::from_raw_parts(v.add(uv_offset), w / 2);
        let out_row = slice::from_raw_parts_mut(out.add((row * crop_w) as usize), w);
        convert_row_pairs(y_row, u_row, v_row, out_row);
    }
}

fn convert_row_pairs(y: &[u8], u: &[u8], v: &[u8], out: &mut [u32]) {
    for (((pair, out_pair), &u), &v) in y.chunks_exact(2).zip(out.chunks_exact_mut(2)).zip(u).zip(v) {
        let d = u as i32 - 128;
        let e = v as i32 - 128;
        for k in 0..2 {
            let c = (pair[k] as i32 - 16) * 298;
            let r = ((c + 459 * e + 128) >> 8).clamp(0, 255) as u32;
            let g = ((c - 55 * d - 136 * e + 128) >> 8).clamp(0, 255) as u32;
            let b = ((c + 541 * d + 128) >> 8).clamp(0, 255) as u32;
            out_pair[k] = 0xFF00_0000 | r << 16 | g << 8 | b;
        }
    }
}
