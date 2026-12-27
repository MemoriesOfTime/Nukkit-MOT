//! High-throughput batch Bedrock movement & motion packet wire encoders and VarUInt batch framers.
//!
//! Designed for zero-allocation single-pass FFM serialization across the entire Bedrock
//! multiversion protocol window (`589..=2225+`, `1.20.0..=1.26.60+`) with 100% byte-for-byte
//! wire parity against `MoveEntityDeltaPacket`, `MoveEntityAbsolutePacket`,
//! `SetEntityMotionPacket`, and `PacketBatcher`.

pub const ERR_INVALID_ARG: i32 = -1;
pub const ERR_INSUFFICIENT_SPACE: i32 = -2;

const FLAG_HAS_X: i32 = 0b1;
const FLAG_HAS_Y: i32 = 0b10;
const FLAG_HAS_Z: i32 = 0b100;
const FLAG_HAS_PITCH: i32 = 0b1000;
const FLAG_HAS_YAW: i32 = 0b1_0000;
const FLAG_HAS_HEAD_YAW: i32 = 0b10_0000;
const FLAG_ON_GROUND: i32 = 0b100_0000;
const FLAG_FORCE_MOVE_LOCAL_ENTITY: i32 = 0b1_0000_0000;
const FLAG_FORCE_COMPLETION: i32 = 0b10_0000_0000;

/// Exact unsigned VarLong byte size (`1..=10`), matching `DataPacket.unsignedVarLongSize(long)`.
#[inline(always)]
pub fn unsigned_varlong_size(v: u64) -> usize {
    if v == 0 {
        1
    } else {
        let bits = 64 - (v.leading_zeros() as usize);
        (bits + 6) / 7
    }
}

/// Exact unsigned VarInt byte size (`1..=5`), matching `PacketBatcher` prefix sizing.
#[inline(always)]
pub fn unsigned_varint_size(v: u32) -> usize {
    if v == 0 {
        1
    } else {
        let bits = 32 - (v.leading_zeros() as usize);
        (bits + 6) / 7
    }
}

#[inline(always)]
fn write_unsigned_varlong_unchecked(out: &mut [u8], mut idx: usize, mut v: u64) -> usize {
    while (v & !0x7Fu64) != 0 {
        unsafe {
            *out.get_unchecked_mut(idx) = ((v as u8) & 0x7F) | 0x80;
        }
        idx += 1;
        v >>= 7;
    }
    unsafe {
        *out.get_unchecked_mut(idx) = v as u8;
    }
    idx + 1
}

#[inline(always)]
fn write_unsigned_varint_unchecked(out: &mut [u8], mut idx: usize, mut v: u32) -> usize {
    while (v & !0x7Fu32) != 0 {
        unsafe {
            *out.get_unchecked_mut(idx) = ((v as u8) & 0x7F) | 0x80;
        }
        idx += 1;
        v >>= 7;
    }
    unsafe {
        *out.get_unchecked_mut(idx) = v as u8;
    }
    idx + 1
}

#[inline(always)]
fn write_le_u32_unchecked(out: &mut [u8], idx: usize, bits: u32) -> usize {
    let bytes = bits.to_le_bytes();
    unsafe {
        std::ptr::copy_nonoverlapping(bytes.as_ptr(), out.as_mut_ptr().add(idx), 4);
    }
    idx + 4
}

/// Matches Java `(byte) (angle / 1.40625)` (`d2i` saturating conversion followed by `i2b` low-8-bit narrowing).
#[inline(always)]
fn rotation_byte(angle_deg: f64) -> u8 {
    ((angle_deg / 1.40625f64) as i32) as u8
}

#[inline(always)]
fn move_delta_exact_len(eid: u64, flags: i32, bucket: i32) -> usize {
    let payload = (if (flags & FLAG_HAS_X) != 0 { 4 } else { 0 })
        + (if (flags & FLAG_HAS_Y) != 0 { 4 } else { 0 })
        + (if (flags & FLAG_HAS_Z) != 0 { 4 } else { 0 })
        + (if (flags & FLAG_HAS_PITCH) != 0 { 1 } else { 0 })
        + (if (flags & FLAG_HAS_YAW) != 0 { 1 } else { 0 })
        + (if (flags & FLAG_HAS_HEAD_YAW) != 0 { 1 } else { 0 });
    let framing = if bucket == 0 {
        2
    } else if bucket == 1 {
        10
    } else {
        11
    };
    1 + unsigned_varlong_size(eid) + framing + payload
}

ffi_export! { -1;
/// Encodes `n` `MoveEntityDeltaPacket` records in a single native pass across all modern Bedrock
/// protocol buckets:
/// - `bucket = 0`: `v1_16_100 .. < v1_26_40` (`419..=2167`) — 2-byte LE flags header + present fields
/// - `bucket = 1`: `v1_26_40 .. < v1_26_50_27` (`2168..=2191`) — per-field optional booleans + 4 state booleans
/// - `bucket = 2`: `>= v1_26_50_27` (`2192..=2225+`) — `bucket 1` + trailing `UnsignedVarLong(0)` ticks byte
///
/// Arguments:
/// - `pid`: `(MoveEntityDeltaPacket.NETWORK_ID & 0xFF)` (normally `0x6F`)
/// - `n`: number of packets (`>= 0`)
/// - `eids_ptr`: `u64[n]` runtime entity IDs
/// - `flags_ptr`: `i32[n]` raw `packet.flags`
/// - `bool_masks_ptr`: `u8[n]` packed `(onGround ? 1 : 0) | (forceMove ? 2 : 0) | (forceMoveLocalEntity ? 4 : 0) | (forceCompletion ? 8 : 0)`
/// - `xyz_bits_ptr`: `u32[3 * n]` `[Float.floatToRawIntBits(x), y, z]` per packet
/// - `rot_deg_ptr`: `f64[3 * n]` `[pitchDelta, yawDelta, headYawDelta]` per packet
/// - `bucket`: `0`, `1`, or `2`
/// - `with_varuint_frame`: if non-zero, prepends `[UnsignedVarInt packetLen]` before every packet (ready for `BatchPacket`)
/// - `out_ptr`, `out_cap`: destination byte buffer
/// - `out_end_offsets_ptr`: optional `i32[n]` receiving the cumulative end offset of each written entry inside `out[0..written]` (may be null)
///
/// Returns total bytes written `>= 0`, `ERR_INVALID_ARG` (`-1`), or `ERR_INSUFFICIENT_SPACE` (`-2`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_net_encode_move_delta_batch(
    pid: i32,
    n: i32,
    eids_ptr: *const u64,
    flags_ptr: *const i32,
    bool_masks_ptr: *const u8,
    xyz_bits_ptr: *const u32,
    rot_deg_ptr: *const f64,
    bucket: i32,
    with_varuint_frame: i32,
    out_ptr: *mut u8,
    out_cap: i32,
    out_end_offsets_ptr: *mut i32,
) -> i32 {
    if n < 0 || out_cap < 0 || !matches!(bucket, 0..=2) {
        return ERR_INVALID_ARG;
    }
    if n == 0 {
        return 0;
    }
    if eids_ptr.is_null()
        || flags_ptr.is_null()
        || bool_masks_ptr.is_null()
        || xyz_bits_ptr.is_null()
        || rot_deg_ptr.is_null()
        || out_ptr.is_null()
    {
        return ERR_INVALID_ARG;
    }

    let count = n as usize;
    let Some(count3) = count.checked_mul(3) else {
        return ERR_INVALID_ARG;
    };
    let eids = unsafe { std::slice::from_raw_parts(eids_ptr, count) };
    let flags_arr = unsafe { std::slice::from_raw_parts(flags_ptr, count) };
    let bool_masks = unsafe { std::slice::from_raw_parts(bool_masks_ptr, count) };
    let xyz_bits = unsafe { std::slice::from_raw_parts(xyz_bits_ptr, count3) };
    let rot_deg = unsafe { std::slice::from_raw_parts(rot_deg_ptr, count3) };
    let out = unsafe { std::slice::from_raw_parts_mut(out_ptr, out_cap as usize) };
    let mut end_offsets = if out_end_offsets_ptr.is_null() {
        None
    } else {
        Some(unsafe { std::slice::from_raw_parts_mut(out_end_offsets_ptr, count) })
    };

    let pid_byte = (pid & 0xFF) as u8;
    let framed = with_varuint_frame != 0;
    let mut pos = 0usize;

    for i in 0..count {
        let eid = unsafe { *eids.get_unchecked(i) };
        let flags = unsafe { *flags_arr.get_unchecked(i) };
        let bmask = unsafe { *bool_masks.get_unchecked(i) };
        let pkt_len = move_delta_exact_len(eid, flags, bucket);
        let frame_hdr = if framed {
            unsigned_varint_size(pkt_len as u32)
        } else {
            0
        };
        let Some(needed_end) = pos.checked_add(frame_hdr + pkt_len) else {
            return ERR_INVALID_ARG;
        };
        if needed_end > out.len() {
            return ERR_INSUFFICIENT_SPACE;
        }

        if framed {
            // Note: max MoveEntityDeltaPacket length is 1 + 10 + 11 + 15 = 37 bytes < 128 -> always 1 byte,
            // but use general helper to stay formally exact.
            pos = write_unsigned_varint_unchecked(out, pos, pkt_len as u32);
        }

        let pkt_start = pos;
        unsafe {
            *out.get_unchecked_mut(pos) = pid_byte;
        }
        pos = write_unsigned_varlong_unchecked(out, pos + 1, eid);

        let base3 = i * 3;
        if bucket == 0 {
            unsafe {
                *out.get_unchecked_mut(pos) = (flags & 0xFF) as u8;
                *out.get_unchecked_mut(pos + 1) = (((flags as u32) >> 8) & 0xFF) as u8;
            }
            pos += 2;
            if (flags & FLAG_HAS_X) != 0 {
                pos = write_le_u32_unchecked(out, pos, unsafe { *xyz_bits.get_unchecked(base3) });
            }
            if (flags & FLAG_HAS_Y) != 0 {
                pos = write_le_u32_unchecked(out, pos, unsafe { *xyz_bits.get_unchecked(base3 + 1) });
            }
            if (flags & FLAG_HAS_Z) != 0 {
                pos = write_le_u32_unchecked(out, pos, unsafe { *xyz_bits.get_unchecked(base3 + 2) });
            }
            if (flags & FLAG_HAS_PITCH) != 0 {
                unsafe {
                    *out.get_unchecked_mut(pos) = rotation_byte(*rot_deg.get_unchecked(base3));
                }
                pos += 1;
            }
            if (flags & FLAG_HAS_YAW) != 0 {
                unsafe {
                    *out.get_unchecked_mut(pos) = rotation_byte(*rot_deg.get_unchecked(base3 + 1));
                }
                pos += 1;
            }
            if (flags & FLAG_HAS_HEAD_YAW) != 0 {
                unsafe {
                    *out.get_unchecked_mut(pos) = rotation_byte(*rot_deg.get_unchecked(base3 + 2));
                }
                pos += 1;
            }
        } else {
            if (flags & FLAG_HAS_X) != 0 {
                unsafe { *out.get_unchecked_mut(pos) = 1; }
                pos = write_le_u32_unchecked(out, pos + 1, unsafe { *xyz_bits.get_unchecked(base3) });
            } else {
                unsafe { *out.get_unchecked_mut(pos) = 0; }
                pos += 1;
            }
            if (flags & FLAG_HAS_Y) != 0 {
                unsafe { *out.get_unchecked_mut(pos) = 1; }
                pos = write_le_u32_unchecked(out, pos + 1, unsafe { *xyz_bits.get_unchecked(base3 + 1) });
            } else {
                unsafe { *out.get_unchecked_mut(pos) = 0; }
                pos += 1;
            }
            if (flags & FLAG_HAS_Z) != 0 {
                unsafe { *out.get_unchecked_mut(pos) = 1; }
                pos = write_le_u32_unchecked(out, pos + 1, unsafe { *xyz_bits.get_unchecked(base3 + 2) });
            } else {
                unsafe { *out.get_unchecked_mut(pos) = 0; }
                pos += 1;
            }
            if (flags & FLAG_HAS_PITCH) != 0 {
                unsafe {
                    *out.get_unchecked_mut(pos) = 1;
                    *out.get_unchecked_mut(pos + 1) = rotation_byte(*rot_deg.get_unchecked(base3));
                }
                pos += 2;
            } else {
                unsafe { *out.get_unchecked_mut(pos) = 0; }
                pos += 1;
            }
            if (flags & FLAG_HAS_YAW) != 0 {
                unsafe {
                    *out.get_unchecked_mut(pos) = 1;
                    *out.get_unchecked_mut(pos + 1) = rotation_byte(*rot_deg.get_unchecked(base3 + 1));
                }
                pos += 2;
            } else {
                unsafe { *out.get_unchecked_mut(pos) = 0; }
                pos += 1;
            }
            if (flags & FLAG_HAS_HEAD_YAW) != 0 {
                unsafe {
                    *out.get_unchecked_mut(pos) = 1;
                    *out.get_unchecked_mut(pos + 1) = rotation_byte(*rot_deg.get_unchecked(base3 + 2));
                }
                pos += 2;
            } else {
                unsafe { *out.get_unchecked_mut(pos) = 0; }
                pos += 1;
            }
            unsafe {
                *out.get_unchecked_mut(pos) = if (flags & FLAG_ON_GROUND) != 0 || (bmask & 1) != 0 { 1 } else { 0 };
                *out.get_unchecked_mut(pos + 1) = if (bmask & 2) != 0 { 1 } else { 0 };
                *out.get_unchecked_mut(pos + 2) = if (flags & FLAG_FORCE_MOVE_LOCAL_ENTITY) != 0 || (bmask & 4) != 0 { 1 } else { 0 };
                *out.get_unchecked_mut(pos + 3) = if (flags & FLAG_FORCE_COMPLETION) != 0 || (bmask & 8) != 0 { 1 } else { 0 };
            }
            pos += 4;
            if bucket == 2 {
                unsafe { *out.get_unchecked_mut(pos) = 0; }
                pos += 1;
            }
        }
        debug_assert_eq!(pos - pkt_start, pkt_len);
        if let Some(ref mut offs) = end_offsets {
            offs[i] = pos as i32;
        }
    }

    i32::try_from(pos).unwrap_or(ERR_INSUFFICIENT_SPACE)
}
}

ffi_export! { -1;
/// Encodes `n` `MoveEntityAbsolutePacket` (`protocol >= 274`) records in a single pass.
/// Wire layout per packet:
/// `[pid][UnsignedVarLong eid][u8 move_flags][LE f32 x][LE f32 y][LE f32 z][u8 pitch][u8 yaw][u8 headYaw]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_net_encode_move_abs_batch(
    pid: i32,
    n: i32,
    eids_ptr: *const u64,
    move_flags_ptr: *const u8,
    xyz_bits_ptr: *const u32,
    rot_deg_ptr: *const f64,
    with_varuint_frame: i32,
    out_ptr: *mut u8,
    out_cap: i32,
    out_end_offsets_ptr: *mut i32,
) -> i32 {
    if n < 0 || out_cap < 0 {
        return ERR_INVALID_ARG;
    }
    if n == 0 {
        return 0;
    }
    if eids_ptr.is_null()
        || move_flags_ptr.is_null()
        || xyz_bits_ptr.is_null()
        || rot_deg_ptr.is_null()
        || out_ptr.is_null()
    {
        return ERR_INVALID_ARG;
    }

    let count = n as usize;
    let Some(count3) = count.checked_mul(3) else {
        return ERR_INVALID_ARG;
    };
    let eids = unsafe { std::slice::from_raw_parts(eids_ptr, count) };
    let move_flags = unsafe { std::slice::from_raw_parts(move_flags_ptr, count) };
    let xyz_bits = unsafe { std::slice::from_raw_parts(xyz_bits_ptr, count3) };
    let rot_deg = unsafe { std::slice::from_raw_parts(rot_deg_ptr, count3) };
    let out = unsafe { std::slice::from_raw_parts_mut(out_ptr, out_cap as usize) };
    let mut end_offsets = if out_end_offsets_ptr.is_null() {
        None
    } else {
        Some(unsafe { std::slice::from_raw_parts_mut(out_end_offsets_ptr, count) })
    };

    let pid_byte = (pid & 0xFF) as u8;
    let framed = with_varuint_frame != 0;
    let mut pos = 0usize;

    for i in 0..count {
        let eid = unsafe { *eids.get_unchecked(i) };
        let pkt_len = 1 + unsigned_varlong_size(eid) + 1 + 12 + 3;
        let frame_hdr = if framed {
            unsigned_varint_size(pkt_len as u32)
        } else {
            0
        };
        let Some(needed_end) = pos.checked_add(frame_hdr + pkt_len) else {
            return ERR_INVALID_ARG;
        };
        if needed_end > out.len() {
            return ERR_INSUFFICIENT_SPACE;
        }
        if framed {
            pos = write_unsigned_varint_unchecked(out, pos, pkt_len as u32);
        }
        unsafe {
            *out.get_unchecked_mut(pos) = pid_byte;
        }
        pos = write_unsigned_varlong_unchecked(out, pos + 1, eid);
        unsafe {
            *out.get_unchecked_mut(pos) = *move_flags.get_unchecked(i);
        }
        pos += 1;
        let base3 = i * 3;
        pos = write_le_u32_unchecked(out, pos, unsafe { *xyz_bits.get_unchecked(base3) });
        pos = write_le_u32_unchecked(out, pos, unsafe { *xyz_bits.get_unchecked(base3 + 1) });
        pos = write_le_u32_unchecked(out, pos, unsafe { *xyz_bits.get_unchecked(base3 + 2) });
        unsafe {
            *out.get_unchecked_mut(pos) = rotation_byte(*rot_deg.get_unchecked(base3));
            *out.get_unchecked_mut(pos + 1) = rotation_byte(*rot_deg.get_unchecked(base3 + 1));
            *out.get_unchecked_mut(pos + 2) = rotation_byte(*rot_deg.get_unchecked(base3 + 2));
        }
        pos += 3;
        if let Some(ref mut offs) = end_offsets {
            offs[i] = pos as i32;
        }
    }

    i32::try_from(pos).unwrap_or(ERR_INSUFFICIENT_SPACE)
}
}

ffi_export! { -1;
/// Encodes `n` `SetEntityMotionPacket` (`protocol > 274`) records in a single pass.
/// - `bucket = 0`: `< v1_20_70` (`< 662`) — `[pid][UnsignedVarLong eid][LE f32 mx, my, mz]`
/// - `bucket = 1`: `>= v1_20_70` (`>= 662`) — `[pid][UnsignedVarLong eid][LE f32 mx, my, mz][UnsignedVarLong tick]`
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_net_encode_motion_batch(
    pid: i32,
    n: i32,
    eids_ptr: *const u64,
    motion_bits_ptr: *const u32,
    ticks_ptr: *const u64,
    bucket: i32,
    with_varuint_frame: i32,
    out_ptr: *mut u8,
    out_cap: i32,
    out_end_offsets_ptr: *mut i32,
) -> i32 {
    if n < 0 || out_cap < 0 || !matches!(bucket, 0..=1) {
        return ERR_INVALID_ARG;
    }
    if n == 0 {
        return 0;
    }
    if eids_ptr.is_null()
        || motion_bits_ptr.is_null()
        || (bucket == 1 && ticks_ptr.is_null())
        || out_ptr.is_null()
    {
        return ERR_INVALID_ARG;
    }

    let count = n as usize;
    let Some(count3) = count.checked_mul(3) else {
        return ERR_INVALID_ARG;
    };
    let eids = unsafe { std::slice::from_raw_parts(eids_ptr, count) };
    let motion_bits = unsafe { std::slice::from_raw_parts(motion_bits_ptr, count3) };
    let ticks = if bucket == 1 {
        unsafe { std::slice::from_raw_parts(ticks_ptr, count) }
    } else {
        &[][..]
    };
    let out = unsafe { std::slice::from_raw_parts_mut(out_ptr, out_cap as usize) };
    let mut end_offsets = if out_end_offsets_ptr.is_null() {
        None
    } else {
        Some(unsafe { std::slice::from_raw_parts_mut(out_end_offsets_ptr, count) })
    };

    let pid_byte = (pid & 0xFF) as u8;
    let framed = with_varuint_frame != 0;
    let mut pos = 0usize;

    for i in 0..count {
        let eid = unsafe { *eids.get_unchecked(i) };
        let tick = if bucket == 1 {
            unsafe { *ticks.get_unchecked(i) }
        } else {
            0
        };
        let pkt_len = 1
            + unsigned_varlong_size(eid)
            + 12
            + if bucket == 1 {
                unsigned_varlong_size(tick)
            } else {
                0
            };
        let frame_hdr = if framed {
            unsigned_varint_size(pkt_len as u32)
        } else {
            0
        };
        let Some(needed_end) = pos.checked_add(frame_hdr + pkt_len) else {
            return ERR_INVALID_ARG;
        };
        if needed_end > out.len() {
            return ERR_INSUFFICIENT_SPACE;
        }
        if framed {
            pos = write_unsigned_varint_unchecked(out, pos, pkt_len as u32);
        }
        unsafe {
            *out.get_unchecked_mut(pos) = pid_byte;
        }
        pos = write_unsigned_varlong_unchecked(out, pos + 1, eid);
        let base3 = i * 3;
        pos = write_le_u32_unchecked(out, pos, unsafe { *motion_bits.get_unchecked(base3) });
        pos = write_le_u32_unchecked(out, pos, unsafe { *motion_bits.get_unchecked(base3 + 1) });
        pos = write_le_u32_unchecked(out, pos, unsafe { *motion_bits.get_unchecked(base3 + 2) });
        if bucket == 1 {
            pos = write_unsigned_varlong_unchecked(out, pos, tick);
        }
        if let Some(ref mut offs) = end_offsets {
            offs[i] = pos as i32;
        }
    }

    i32::try_from(pos).unwrap_or(ERR_INSUFFICIENT_SPACE)
}
}

ffi_export! { -1;
/// Frames `count` packet slices (`src[offsets[i] .. offsets[i] + lengths[i]]`) with Bedrock
/// `BatchPacket` unsigned VarInt length prefixes into `dst[0..dst_cap]` in a single pass.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_net_frame_varuint_slices(
    src_ptr: *const u8,
    src_len: i32,
    offsets_ptr: *const i32,
    lengths_ptr: *const i32,
    count: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
) -> i32 {
    if count < 0 || src_len < 0 || dst_cap < 0 {
        return ERR_INVALID_ARG;
    }
    if count == 0 {
        return 0;
    }
    if offsets_ptr.is_null() || lengths_ptr.is_null() || dst_ptr.is_null() || (src_len > 0 && src_ptr.is_null()) {
        return ERR_INVALID_ARG;
    }
    if (src_ptr as usize) == (dst_ptr as usize) {
        return ERR_INVALID_ARG;
    }

    let n = count as usize;
    let src = if src_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(src_ptr, src_len as usize) }
    };
    let offsets = unsafe { std::slice::from_raw_parts(offsets_ptr, n) };
    let lengths = unsafe { std::slice::from_raw_parts(lengths_ptr, n) };
    let dst = unsafe { std::slice::from_raw_parts_mut(dst_ptr, dst_cap as usize) };

    let mut pos = 0usize;
    for i in 0..n {
        let off = offsets[i];
        let len = lengths[i];
        if off < 0 || len < 0 {
            return ERR_INVALID_ARG;
        }
        let off_u = off as usize;
        let len_u = len as usize;
        let Some(src_end) = off_u.checked_add(len_u) else {
            return ERR_INVALID_ARG;
        };
        if src_end > src.len() {
            return ERR_INVALID_ARG;
        }
        let hdr = unsigned_varint_size(len as u32);
        let Some(dst_end) = pos.checked_add(hdr + len_u) else {
            return ERR_INVALID_ARG;
        };
        if dst_end > dst.len() {
            return ERR_INSUFFICIENT_SPACE;
        }
        pos = write_unsigned_varint_unchecked(dst, pos, len as u32);
        if len_u > 0 {
            dst[pos..pos + len_u].copy_from_slice(&src[off_u..src_end]);
            pos += len_u;
        }
    }

    i32::try_from(pos).unwrap_or(ERR_INSUFFICIENT_SPACE)
}
}

#[inline(always)]
fn zigzag32(v: i32) -> u32 {
    ((v << 1) ^ (v >> 31)) as u32
}

#[inline(always)]
fn zigzag64(v: i64) -> u64 {
    ((v << 1) ^ (v >> 63)) as u64
}

#[inline(always)]
fn write_le_u16_unchecked(out: &mut [u8], idx: usize, v: u16) -> usize {
    let bytes = v.to_le_bytes();
    unsafe {
        std::ptr::copy_nonoverlapping(bytes.as_ptr(), out.as_mut_ptr().add(idx), 2);
    }
    idx + 2
}

ffi_export! { -1;
/// Encodes `count` modern Bedrock `EntityMetadata` entries (`protocol >= v1_19_50_20`, optional
/// `extra_type_byte` on `protocol >= v1_26_40`) in ascending key order directly into `out[0..out_cap]`.
///
/// Arguments:
/// - `count`: number of entries (`>= 0`)
/// - `keys_types2x_ptr`: `i32[2 * count]` interleaved `[key, type]`
/// - `vals_ptr`: `i64[count]` primary scalar payload per entry:
///   * `0` (`DATA_TYPE_BYTE`): low 8 bits
///   * `1` (`DATA_TYPE_SHORT`): low 16 bits (LE `i16`)
///   * `2` (`DATA_TYPE_INT`): pre-resolved `i32` (written as zigzag `SignedVarInt`)
///   * `3` (`DATA_TYPE_FLOAT`): `Float.floatToIntBits(f)` in low 32 bits (LE `u32`)
///   * `4` (`DATA_TYPE_STRING`): `((off as i64) << 32) | ((len as u32) as i64)` into `str_bytes`
///   * `6` (`DATA_TYPE_POS`): unused (`aux3x[3*i .. 3*i+3]` holds `[x, y, z]` `i32`)
///   * `7` (`DATA_TYPE_LONG`): `i64` (written as zigzag `SignedVarLong`)
///   * `8` (`DATA_TYPE_VECTOR3F`): unused (`aux3x[3*i .. 3*i+3]` holds `Float.floatToIntBits` for `[x, y, z]`)
/// - `aux3x_ptr`: `i32[3 * count]` auxiliary triples for `POS` and `VECTOR3F` (may be null if unused)
/// - `str_bytes_ptr`, `str_bytes_len`: concatenated UTF-8 bytes for `STRING` entries
/// - `extra_type_byte`: non-zero for `protocol >= v1_26_40` (emits extra raw `(type as u8)` after `UnsignedVarInt(type)`)
/// - `out_ptr`, `out_cap`: destination byte buffer
///
/// Returns total bytes written `>= 1`, `ERR_INVALID_ARG` (`-1`, e.g. `DATA_TYPE_NBT = 5`), or `ERR_INSUFFICIENT_SPACE` (`-2`).
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_net_encode_entity_metadata(
    count: i32,
    keys_types2x_ptr: *const i32,
    vals_ptr: *const i64,
    aux3x_ptr: *const i32,
    str_bytes_ptr: *const u8,
    str_bytes_len: i32,
    extra_type_byte: i32,
    out_ptr: *mut u8,
    out_cap: i32,
) -> i32 {
    if count < 0 || str_bytes_len < 0 || out_cap < 0 || out_ptr.is_null() {
        return ERR_INVALID_ARG;
    }
    if str_bytes_len > 0 && str_bytes_ptr.is_null() {
        return ERR_INVALID_ARG;
    }
    let n = count as usize;
    if n > 0 && (keys_types2x_ptr.is_null() || vals_ptr.is_null()) {
        return ERR_INVALID_ARG;
    }
    let out = unsafe { std::slice::from_raw_parts_mut(out_ptr, out_cap as usize) };
    let count_hdr = unsigned_varint_size(count as u32);
    if out.len() < count_hdr {
        return ERR_INSUFFICIENT_SPACE;
    }
    let mut pos = write_unsigned_varint_unchecked(out, 0, count as u32);
    if n == 0 {
        return pos as i32;
    }

    let Some(n2) = n.checked_mul(2) else {
        return ERR_INVALID_ARG;
    };
    let Some(n3) = n.checked_mul(3) else {
        return ERR_INVALID_ARG;
    };
    let kt = unsafe { std::slice::from_raw_parts(keys_types2x_ptr, n2) };
    let vals = unsafe { std::slice::from_raw_parts(vals_ptr, n) };
    let aux = if aux3x_ptr.is_null() {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(aux3x_ptr, n3) }
    };
    let str_bytes = if str_bytes_len == 0 {
        &[][..]
    } else {
        unsafe { std::slice::from_raw_parts(str_bytes_ptr, str_bytes_len as usize) }
    };
    let extra = extra_type_byte != 0;

    for i in 0..n {
        let key = kt[i * 2];
        let ty = kt[i * 2 + 1];
        if key < 0 || ty < 0 {
            return ERR_INVALID_ARG;
        }
        let key_u = key as u32;
        let ty_u = ty as u32;
        let val = vals[i];

        let val_len = match ty {
            0 => 1usize,
            1 => 2usize,
            2 => unsigned_varint_size(zigzag32(val as i32)),
            3 => 4usize,
            4 => {
                let s_off = (val >> 32) as i32;
                let s_len = (val & 0xFFFF_FFFF) as i32;
                if s_off < 0 || s_len < 0 {
                    return ERR_INVALID_ARG;
                }
                let s_off_u = s_off as usize;
                let s_len_u = s_len as usize;
                if s_off_u.checked_add(s_len_u).is_none_or(|e| e > str_bytes.len()) {
                    return ERR_INVALID_ARG;
                }
                unsigned_varint_size(s_len as u32) + s_len_u
            }
            6 => {
                if aux.len() < n3 {
                    return ERR_INVALID_ARG;
                }
                let b3 = i * 3;
                unsigned_varint_size(zigzag32(aux[b3]))
                    + unsigned_varint_size(zigzag32(aux[b3 + 1]))
                    + unsigned_varint_size(zigzag32(aux[b3 + 2]))
            }
            7 => unsigned_varlong_size(zigzag64(val)),
            8 => {
                if aux.len() < n3 {
                    return ERR_INVALID_ARG;
                }
                12usize
            }
            _ => return ERR_INVALID_ARG,
        };

        let hdr_len = unsigned_varint_size(key_u) + unsigned_varint_size(ty_u) + usize::from(extra);
        let Some(needed_end) = pos.checked_add(hdr_len + val_len) else {
            return ERR_INVALID_ARG;
        };
        if needed_end > out.len() {
            return ERR_INSUFFICIENT_SPACE;
        }

        pos = write_unsigned_varint_unchecked(out, pos, key_u);
        pos = write_unsigned_varint_unchecked(out, pos, ty_u);
        if extra {
            unsafe {
                *out.get_unchecked_mut(pos) = (ty_u & 0xFF) as u8;
            }
            pos += 1;
        }

        match ty {
            0 => {
                unsafe {
                    *out.get_unchecked_mut(pos) = (val & 0xFF) as u8;
                }
                pos += 1;
            }
            1 => {
                pos = write_le_u16_unchecked(out, pos, (val & 0xFFFF) as u16);
            }
            2 => {
                pos = write_unsigned_varint_unchecked(out, pos, zigzag32(val as i32));
            }
            3 => {
                pos = write_le_u32_unchecked(out, pos, val as u32);
            }
            4 => {
                let s_off_u = ((val >> 32) as i32) as usize;
                let s_len_u = ((val & 0xFFFF_FFFF) as i32) as usize;
                pos = write_unsigned_varint_unchecked(out, pos, s_len_u as u32);
                if s_len_u > 0 {
                    out[pos..pos + s_len_u].copy_from_slice(&str_bytes[s_off_u..s_off_u + s_len_u]);
                    pos += s_len_u;
                }
            }
            6 => {
                let b3 = i * 3;
                pos = write_unsigned_varint_unchecked(out, pos, zigzag32(aux[b3]));
                pos = write_unsigned_varint_unchecked(out, pos, zigzag32(aux[b3 + 1]));
                pos = write_unsigned_varint_unchecked(out, pos, zigzag32(aux[b3 + 2]));
            }
            7 => {
                pos = write_unsigned_varlong_unchecked(out, pos, zigzag64(val));
            }
            8 => {
                let b3 = i * 3;
                pos = write_le_u32_unchecked(out, pos, aux[b3] as u32);
                pos = write_le_u32_unchecked(out, pos, aux[b3 + 1] as u32);
                pos = write_le_u32_unchecked(out, pos, aux[b3 + 2] as u32);
            }
            _ => unreachable!(),
        }
    }

    i32::try_from(pos).unwrap_or(ERR_INSUFFICIENT_SPACE)
}
}

/// Protocol feature bitflags passed from Java `PlayerAuthInputPacket.decode()` to
/// `nukkit_net_decode_player_auth_input`.
pub const PF_AUTH_V1_19_0_29: i32 = 1 << 0;
pub const PF_AUTH_V1_19_70_24: i32 = 1 << 1;
pub const PF_AUTH_V1_20_60: i32 = 1 << 2;
pub const PF_AUTH_V1_20_70: i32 = 1 << 3;
pub const PF_AUTH_V1_21_40: i32 = 1 << 4;
pub const PF_AUTH_V1_21_50: i32 = 1 << 5;
pub const PF_AUTH_V2168: i32 = 1 << 6;
pub const PF_AUTH_V2192: i32 = 1 << 7;

/// Output presence mask written into `out_ints4[0]` by `nukkit_net_decode_player_auth_input`.
pub const OUT_AUTH_HAS_INTERACTION_MODEL: i32 = 1 << 0;
pub const OUT_AUTH_HAS_INTERACT_ROT: i32 = 1 << 1;
pub const OUT_AUTH_HAS_VR_GAZE: i32 = 1 << 2;
pub const OUT_AUTH_HAS_VEHICLE_ROT: i32 = 1 << 3;
pub const OUT_AUTH_HAS_PREDICTED_VEHICLE: i32 = 1 << 4;
pub const OUT_AUTH_HAS_ANALOG_MOVE: i32 = 1 << 5;
pub const OUT_AUTH_HAS_CAMERA_ORIENTATION: i32 = 1 << 6;
pub const OUT_AUTH_HAS_RAW_MOVE: i32 = 1 << 7;

pub const ERR_COMPLEX_TAIL: i32 = -3;

#[inline(always)]
fn read_bool_slice(src: &[u8], pos: &mut usize) -> Result<bool, i32> {
    if *pos >= src.len() {
        return Err(ERR_INVALID_ARG);
    }
    let b = unsafe { *src.get_unchecked(*pos) };
    *pos += 1;
    Ok(b != 0)
}

#[inline(always)]
fn read_le_i32_bits(src: &[u8], pos: &mut usize) -> Result<i32, i32> {
    if src.len().saturating_sub(*pos) < 4 {
        return Err(ERR_INVALID_ARG);
    }
    let p = *pos;
    *pos = p + 4;
    Ok(i32::from_le_bytes(unsafe {
        [
            *src.get_unchecked(p),
            *src.get_unchecked(p + 1),
            *src.get_unchecked(p + 2),
            *src.get_unchecked(p + 3),
        ]
    }))
}

/// Matches `VarInt.read(BinaryStream, 5)` (`maxSize = 5`, up to 35 bits).
#[inline(always)]
fn read_uvarint_raw5(src: &[u8], pos: &mut usize) -> Result<u64, i32> {
    let mut val = 0u64;
    for step in 0..5u32 {
        if *pos >= src.len() {
            return Err(ERR_INVALID_ARG);
        }
        let b = unsafe { *src.get_unchecked(*pos) };
        *pos += 1;
        if (b & 0x80) == 0 {
            return Ok(val | (((b & 0x7F) as u64) << (step * 7)));
        }
        val |= ((b & 0x7F) as u64) << (step * 7);
    }
    Err(ERR_INVALID_ARG)
}

/// Matches `VarInt.read(BinaryStream, 10)` (`maxSize = 10`, up to 70 bits truncated to `u64`).
#[inline(always)]
fn read_uvarlong_raw10(src: &[u8], pos: &mut usize) -> Result<u64, i32> {
    let mut val = 0u64;
    for step in 0..10u32 {
        if *pos >= src.len() {
            return Err(ERR_INVALID_ARG);
        }
        let b = unsafe { *src.get_unchecked(*pos) };
        *pos += 1;
        let shift = step * 7;
        let chunk = if shift < 64 {
            ((b & 0x7F) as u64) << shift
        } else {
            0
        };
        if (b & 0x80) == 0 {
            return Ok(val | chunk);
        }
        val |= chunk;
    }
    Err(ERR_INVALID_ARG)
}

#[inline(always)]
fn unzigzag32_from_raw5(v: u64) -> i32 {
    ((v >> 1) as i32) ^ -((v & 1) as i32)
}

#[inline(always)]
fn unzigzag64_from_raw10(v: u64) -> i64 {
    ((v >> 1) as i64) ^ -((v & 1) as i64)
}

#[inline(always)]
fn decode_one_player_auth_input(
    src: &[u8],
    proto_flags: i32,
    action_limit: i32,
    complex_bits_lo: u64,
    vehicle_bit_lo: u64,
    out_fbits: &mut [i32],
    out_longs: &mut [i64],
    out_ints5: &mut [i32],
) -> i32 {
    if src.len() < 38 {
        out_ints5[0] = ERR_INVALID_ARG;
        return ERR_INVALID_ARG;
    }
    let mut fbits = [0i32; 25];
    let mut pos = 0usize;

    for slot in fbits.iter_mut().take(8) {
        let Ok(v) = read_le_i32_bits(src, &mut pos) else {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        };
        *slot = v;
    }

    let v2168 = (proto_flags & PF_AUTH_V2168) != 0;
    let v2192 = (proto_flags & PF_AUTH_V2192) != 0;
    let mut bits0 = 0u64;
    let mut bits1 = 0u64;

    if v2168 {
        if !v2192 && read_bool_slice(src, &mut pos).is_err() {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        }
        let Ok(raw_count) = read_uvarint_raw5(src, &mut pos) else {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        };
        let count = raw_count as i32;
        if !(0..=256).contains(&count) {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        }
        for _ in 0..(count as usize) {
            let Ok(raw_ord) = read_uvarint_raw5(src, &mut pos) else {
                out_ints5[0] = ERR_INVALID_ARG;
                return ERR_INVALID_ARG;
            };
            let ord = unzigzag32_from_raw5(raw_ord);
            if ord >= 0 && ord < action_limit {
                if ord < 64 {
                    bits0 |= 1u64 << (ord as u32);
                } else {
                    bits1 |= 1u64 << ((ord - 64) as u32);
                }
            }
        }
    } else {
        let Ok(input_flags) = read_uvarlong_raw10(src, &mut pos) else {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        };
        let limit = (action_limit as u32).min(64);
        bits0 = if limit == 64 {
            input_flags
        } else {
            input_flags & ((1u64 << limit) - 1u64)
        };
        if (bits0 & complex_bits_lo) != 0 {
            out_ints5[0] = ERR_COMPLEX_TAIL;
            return ERR_COMPLEX_TAIL;
        }
    }

    let Ok(raw_input_mode) = read_uvarint_raw5(src, &mut pos) else {
        out_ints5[0] = ERR_INVALID_ARG;
        return ERR_INVALID_ARG;
    };
    let input_mode_ord = raw_input_mode as u32 as i32;

    let Ok(raw_play_mode) = read_uvarint_raw5(src, &mut pos) else {
        out_ints5[0] = ERR_INVALID_ARG;
        return ERR_INVALID_ARG;
    };
    let play_mode_ord = raw_play_mode as u32 as i32;
    if !(0..9).contains(&play_mode_ord) {
        out_ints5[0] = ERR_INVALID_ARG;
        return ERR_INVALID_ARG;
    }

    let mut out_mask = 0i32;
    let mut interaction_model_ord = 0i32;
    if (proto_flags & PF_AUTH_V1_19_0_29) != 0 {
        let Ok(raw_im) = read_uvarint_raw5(src, &mut pos) else {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        };
        interaction_model_ord = if v2168 {
            unzigzag32_from_raw5(raw_im)
        } else {
            raw_im as u32 as i32
        };
        if !(0..3).contains(&interaction_model_ord) {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        }
        out_mask |= OUT_AUTH_HAS_INTERACTION_MODEL;
    }

    if (proto_flags & PF_AUTH_V1_21_40) != 0 {
        let (Ok(irx), Ok(iry)) = (read_le_i32_bits(src, &mut pos), read_le_i32_bits(src, &mut pos)) else {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        };
        fbits[8] = irx;
        fbits[9] = iry;
        out_mask |= OUT_AUTH_HAS_INTERACT_ROT;
    } else if play_mode_ord == 4 {
        let (Ok(vx), Ok(vy), Ok(vz)) = (
            read_le_i32_bits(src, &mut pos),
            read_le_i32_bits(src, &mut pos),
            read_le_i32_bits(src, &mut pos),
        ) else {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        };
        fbits[10] = vx;
        fbits[11] = vy;
        fbits[12] = vz;
        out_mask |= OUT_AUTH_HAS_VR_GAZE;
    }

    let Ok(tick) = read_uvarlong_raw10(src, &mut pos) else {
        out_ints5[0] = ERR_INVALID_ARG;
        return ERR_INVALID_ARG;
    };
    let (Ok(dx), Ok(dy), Ok(dz)) = (
        read_le_i32_bits(src, &mut pos),
        read_le_i32_bits(src, &mut pos),
        read_le_i32_bits(src, &mut pos),
    ) else {
        out_ints5[0] = ERR_INVALID_ARG;
        return ERR_INVALID_ARG;
    };
    fbits[13] = dx;
    fbits[14] = dy;
    fbits[15] = dz;

    let mut predicted_vehicle = 0i64;
    if v2168 {
        let opt_present = |s: &[u8], p: &mut usize| -> Result<bool, i32> {
            let b0 = read_bool_slice(s, p)?;
            if v2192 {
                Ok(b0)
            } else if !b0 {
                Ok(false)
            } else {
                read_bool_slice(s, p)
            }
        };
        for _ in 0..3 {
            match opt_present(src, &mut pos) {
                Ok(false) => {}
                Ok(true) => {
                    out_ints5[0] = ERR_COMPLEX_TAIL;
                    return ERR_COMPLEX_TAIL;
                }
                Err(e) => {
                    out_ints5[0] = e;
                    return e;
                }
            }
        }
        match opt_present(src, &mut pos) {
            Ok(true) => {
                let (Ok(vrx), Ok(vry)) = (read_le_i32_bits(src, &mut pos), read_le_i32_bits(src, &mut pos)) else {
                    out_ints5[0] = ERR_INVALID_ARG;
                    return ERR_INVALID_ARG;
                };
                fbits[16] = vrx;
                fbits[17] = vry;
                out_mask |= OUT_AUTH_HAS_VEHICLE_ROT;
            }
            Ok(false) => {}
            Err(e) => {
                out_ints5[0] = e;
                return e;
            }
        }
        match opt_present(src, &mut pos) {
            Ok(true) => {
                let Ok(raw_pv) = read_uvarlong_raw10(src, &mut pos) else {
                    out_ints5[0] = ERR_INVALID_ARG;
                    return ERR_INVALID_ARG;
                };
                predicted_vehicle = unzigzag64_from_raw10(raw_pv);
                out_mask |= OUT_AUTH_HAS_PREDICTED_VEHICLE;
            }
            Ok(false) => {}
            Err(e) => {
                out_ints5[0] = e;
                return e;
            }
        }
    } else if (proto_flags & PF_AUTH_V1_20_60) != 0 && (bits0 & vehicle_bit_lo) != 0 {
        if (proto_flags & PF_AUTH_V1_20_70) != 0 {
            let (Ok(vrx), Ok(vry)) = (read_le_i32_bits(src, &mut pos), read_le_i32_bits(src, &mut pos)) else {
                out_ints5[0] = ERR_INVALID_ARG;
                return ERR_INVALID_ARG;
            };
            fbits[16] = vrx;
            fbits[17] = vry;
            out_mask |= OUT_AUTH_HAS_VEHICLE_ROT;
        }
        let Ok(raw_pv) = read_uvarlong_raw10(src, &mut pos) else {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        };
        predicted_vehicle = unzigzag64_from_raw10(raw_pv);
        out_mask |= OUT_AUTH_HAS_PREDICTED_VEHICLE;
    }

    if (proto_flags & PF_AUTH_V1_19_70_24) != 0 {
        let (Ok(ax), Ok(ay)) = (read_le_i32_bits(src, &mut pos), read_le_i32_bits(src, &mut pos)) else {
            out_ints5[0] = ERR_INVALID_ARG;
            return ERR_INVALID_ARG;
        };
        fbits[18] = ax;
        fbits[19] = ay;
        out_mask |= OUT_AUTH_HAS_ANALOG_MOVE;

        if (proto_flags & PF_AUTH_V1_21_40) != 0 {
            let (Ok(cx), Ok(cy), Ok(cz)) = (
                read_le_i32_bits(src, &mut pos),
                read_le_i32_bits(src, &mut pos),
                read_le_i32_bits(src, &mut pos),
            ) else {
                out_ints5[0] = ERR_INVALID_ARG;
                return ERR_INVALID_ARG;
            };
            fbits[20] = cx;
            fbits[21] = cy;
            fbits[22] = cz;
            out_mask |= OUT_AUTH_HAS_CAMERA_ORIENTATION;
        }
        if (proto_flags & PF_AUTH_V1_21_50) != 0 {
            let (Ok(rx), Ok(ry)) = (read_le_i32_bits(src, &mut pos), read_le_i32_bits(src, &mut pos)) else {
                out_ints5[0] = ERR_INVALID_ARG;
                return ERR_INVALID_ARG;
            };
            fbits[23] = rx;
            fbits[24] = ry;
            out_mask |= OUT_AUTH_HAS_RAW_MOVE;
        }
    }

    let Ok(consumed) = i32::try_from(pos) else {
        out_ints5[0] = ERR_INVALID_ARG;
        return ERR_INVALID_ARG;
    };
    out_fbits.copy_from_slice(&fbits);
    out_longs[0] = bits0 as i64;
    out_longs[1] = bits1 as i64;
    out_longs[2] = tick as i64;
    out_longs[3] = predicted_vehicle;
    out_ints5[0] = consumed;
    out_ints5[1] = out_mask;
    out_ints5[2] = input_mode_ord;
    out_ints5[3] = play_mode_ord;
    out_ints5[4] = interaction_model_ord;
    consumed
}

ffi_export! { -1;
/// Zero-slice batch `PlayerAuthInputPacket` binary wire decoder across all standard Bedrock
/// protocols (`v1_16_100 .. v1_26_70+`).
///
/// Decodes `count` (`1..=64`) packet slices `[body_ranges2x[2*i] .. body_ranges2x[2*i + 1]]` inside
/// `src_base[0..src_cap]` in a single FFM call with zero `MemorySegment.asSlice` allocations:
/// - `out_float_bits25x`: `25 * count` IEEE-754 `LE i32` float bit slots
/// - `out_longs4x`: `4 * count` (`[bits0, bits1, tick, predictedVehicle]`)
/// - `out_ints5x`: `5 * count` (`[consumed_or_neg_err, outMask, inputModeOrd, playModeOrd, interactionModelOrd]`)
///
/// Any individual packet carrying complex item/block action tails writes `ERR_COMPLEX_TAIL` (`-3`)
/// into its `out_ints5x[5*i]` slot without aborting the remaining packets in the batch.
///
/// Returns the number of fast-decoded packets (`0..=count`), or `< 0` on invalid batch arguments.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_net_decode_player_auth_input_batch(
    src_base_ptr: *const u8,
    src_cap: i32,
    count: i32,
    body_ranges2x_ptr: *const i32,
    proto_flags: i32,
    action_limit: i32,
    complex_bits_lo: u64,
    vehicle_bit_lo: u64,
    out_float_bits25x_ptr: *mut i32,
    out_longs4x_ptr: *mut i64,
    out_ints5x_ptr: *mut i32,
) -> i32 {
    if src_cap <= 0
        || !(1..=64).contains(&count)
        || !(1..=128).contains(&action_limit)
        || src_base_ptr.is_null()
        || body_ranges2x_ptr.is_null()
        || out_float_bits25x_ptr.is_null()
        || out_longs4x_ptr.is_null()
        || out_ints5x_ptr.is_null()
    {
        return ERR_INVALID_ARG;
    }

    let n = count as usize;
    let src_all = unsafe { std::slice::from_raw_parts(src_base_ptr, src_cap as usize) };
    let ranges = unsafe { std::slice::from_raw_parts(body_ranges2x_ptr, n * 2) };
    let out_fbits = unsafe { std::slice::from_raw_parts_mut(out_float_bits25x_ptr, n * 25) };
    let out_longs = unsafe { std::slice::from_raw_parts_mut(out_longs4x_ptr, n * 4) };
    let out_ints5 = unsafe { std::slice::from_raw_parts_mut(out_ints5x_ptr, n * 5) };

    let mut fast_decoded = 0i32;
    for i in 0..n {
        let start = ranges[i * 2];
        let end = ranges[i * 2 + 1];
        if start < 0 || end < start || (end as usize) > src_all.len() {
            out_ints5[i * 5] = ERR_INVALID_ARG;
            continue;
        }
        let rc = decode_one_player_auth_input(
            &src_all[start as usize..end as usize],
            proto_flags,
            action_limit,
            complex_bits_lo,
            vehicle_bit_lo,
            &mut out_fbits[i * 25..(i + 1) * 25],
            &mut out_longs[i * 4..(i + 1) * 4],
            &mut out_ints5[i * 5..(i + 1) * 5],
        );
        if rc >= 0 {
            fast_decoded += 1;
        }
    }
    fast_decoded
}
}

ffi_export! { -1;
/// Zero-slice post-login Bedrock `BatchPacket` scanner (`src_base[src_off .. src_off + src_len]`)
/// framed with `[UnsignedVarInt frameLen][UnsignedVarInt packetHeader][body...]` in a single pass.
///
/// Writes absolute indices into `src_base`:
/// `out_quads4x[4*i .. 4*i + 4] = [frameStartAbs, bodyStartAbs, frameEndAbs, packetId]`
/// for each packet (`packetId = header & 0x3FF`).
///
/// Returns packet count `1..=max_packets` on valid batches, or `< 0` on empty/malformed/over-limit
/// streams so Java's `Network.decodeDecompressedBatch` handles exact exception messages and hex dumps.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_net_scan_varuint_batch(
    src_base_ptr: *const u8,
    src_off: i32,
    src_len: i32,
    max_packets: i32,
    out_quads4x_ptr: *mut i32,
) -> i32 {
    if src_off < 0 || src_len <= 0 || max_packets <= 0 || src_base_ptr.is_null() || out_quads4x_ptr.is_null() {
        return ERR_INVALID_ARG;
    }
    let Some(total_end) = (src_off as usize).checked_add(src_len as usize) else {
        return ERR_INVALID_ARG;
    };
    if total_end > (i32::MAX as usize) {
        return ERR_INVALID_ARG;
    }
    let Some(quads_cap) = (max_packets as usize).checked_mul(4) else {
        return ERR_INVALID_ARG;
    };
    let src = unsafe { std::slice::from_raw_parts(src_base_ptr, total_end) };
    let out_quads = unsafe { std::slice::from_raw_parts_mut(out_quads4x_ptr, quads_cap) };

    scan_varuint_batch_slice(src, src_off as usize, src_len as usize, max_packets as usize, out_quads)
}
}

#[inline]
pub(crate) fn scan_varuint_batch_slice(
    src: &[u8],
    src_off: usize,
    src_len: usize,
    max_pkts: usize,
    out_quads: &mut [i32],
) -> i32 {
    let Some(data_end) = src_off.checked_add(src_len) else {
        return ERR_INVALID_ARG;
    };
    if src_len == 0 || max_pkts == 0 || data_end > src.len() || data_end > (i32::MAX as usize) {
        return ERR_INVALID_ARG;
    }
    let Some(needed_quads) = max_pkts.checked_mul(4) else {
        return ERR_INVALID_ARG;
    };
    if out_quads.len() < needed_quads {
        return ERR_INVALID_ARG;
    }

    let mut cursor = src_off;
    let mut count = 0usize;

    while cursor < data_end {
        if count >= max_pkts {
            return ERR_INSUFFICIENT_SPACE;
        }
        let mut raw_len = 0u64;
        let mut len_shift = 0u32;
        loop {
            if cursor >= data_end {
                return ERR_INVALID_ARG;
            }
            let b = unsafe { *src.get_unchecked(cursor) };
            cursor += 1;
            raw_len |= ((b & 0x7F) as u64) << len_shift;
            if (b & 0x80) == 0 {
                break;
            }
            len_shift += 7;
            if len_shift >= 35 {
                return ERR_INVALID_ARG;
            }
        }
        let requested_len = raw_len as i32;
        if requested_len <= 0 {
            return ERR_INVALID_ARG;
        }
        let frame_start = cursor;
        let rem = data_end - frame_start;
        if rem == 0 {
            return ERR_INVALID_ARG;
        }
        let frame_actual_len = (requested_len as usize).min(rem);
        let frame_end = frame_start + frame_actual_len;
        cursor = frame_end;

        let mut header_val = 0u64;
        let mut header_size = 0u32;
        let mut pos = frame_start;
        loop {
            if pos >= frame_end {
                return ERR_INVALID_ARG;
            }
            let b = unsafe { *src.get_unchecked(pos) };
            pos += 1;
            if (b & 0x80) == 0 {
                header_val |= ((b & 0x7F) as u64) << (header_size * 7);
                break;
            }
            header_val |= ((b & 0x7F) as u64) << (header_size * 7);
            header_size += 1;
            if header_size >= 5 {
                return ERR_INVALID_ARG;
            }
        }
        let packet_id = (header_val as i32) & 0x3FF;
        let base = count * 4;
        out_quads[base] = frame_start as i32;
        out_quads[base + 1] = pos as i32;
        out_quads[base + 2] = frame_end as i32;
        out_quads[base + 3] = packet_id;
        count += 1;
    }

    count as i32
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn move_delta_all_three_protocol_buckets_and_framing_exact() {
        let pid = 0x6Fi32; // MoveEntityDeltaPacket.NETWORK_ID
        let eids = [1u64, 300u64, u64::MAX];
        let flags = [
            FLAG_HAS_X | FLAG_HAS_Y | FLAG_HAS_Z | FLAG_HAS_YAW | FLAG_ON_GROUND,
            FLAG_HAS_PITCH | FLAG_HAS_HEAD_YAW,
            0,
        ];
        let bool_masks = [0b0010u8, 0b1101u8, 0b0000u8];
        let xyz_bits = [
            12.5f32.to_bits(), (-64.25f32).to_bits(), 100.125f32.to_bits(),
            0, 0, 0,
            1.0f32.to_bits(), 2.0f32.to_bits(), 3.0f32.to_bits(),
        ];
        let rot_deg = [
            0.0, 90.0, 0.0,
            -45.0, 0.0, 180.0,
            f64::NAN, 720.0, -360.0,
        ];

        for bucket in 0..=2 {
            let mut raw_out = vec![0u8; 512];
            let mut ends = [0i32; 3];
            let raw_len = unsafe {
                nukkit_net_encode_move_delta_batch(
                    pid,
                    3,
                    eids.as_ptr(),
                    flags.as_ptr(),
                    bool_masks.as_ptr(),
                    xyz_bits.as_ptr(),
                    rot_deg.as_ptr(),
                    bucket,
                    0,
                    raw_out.as_mut_ptr(),
                    raw_out.len() as i32,
                    ends.as_mut_ptr(),
                )
            };
            assert!(raw_len > 0, "bucket={bucket}");
            assert_eq!(ends[2], raw_len);

            let mut framed_out = vec![0u8; 512];
            let framed_len = unsafe {
                nukkit_net_encode_move_delta_batch(
                    pid,
                    3,
                    eids.as_ptr(),
                    flags.as_ptr(),
                    bool_masks.as_ptr(),
                    xyz_bits.as_ptr(),
                    rot_deg.as_ptr(),
                    bucket,
                    1,
                    framed_out.as_mut_ptr(),
                    framed_out.len() as i32,
                    std::ptr::null_mut(),
                )
            };
            // Frame the unframed slices via `nukkit_net_frame_varuint_slices` and assert 100% byte equality!
            let offsets = [0i32, ends[0], ends[1]];
            let lengths = [ends[0], ends[1] - ends[0], ends[2] - ends[1]];
            let mut sliced_framed = vec![0u8; 512];
            let sliced_len = unsafe {
                nukkit_net_frame_varuint_slices(
                    raw_out.as_ptr(),
                    raw_len,
                    offsets.as_ptr(),
                    lengths.as_ptr(),
                    3,
                    sliced_framed.as_mut_ptr(),
                    sliced_framed.len() as i32,
                )
            };
            assert_eq!(framed_len, sliced_len, "bucket={bucket}");
            assert_eq!(
                &framed_out[..framed_len as usize],
                &sliced_framed[..sliced_len as usize],
                "bucket={bucket}"
            );

            // Insufficient space check
            let too_small = unsafe {
                nukkit_net_encode_move_delta_batch(
                    pid,
                    3,
                    eids.as_ptr(),
                    flags.as_ptr(),
                    bool_masks.as_ptr(),
                    xyz_bits.as_ptr(),
                    rot_deg.as_ptr(),
                    bucket,
                    1,
                    framed_out.as_mut_ptr(),
                    framed_len - 1,
                    std::ptr::null_mut(),
                )
            };
            assert_eq!(too_small, ERR_INSUFFICIENT_SPACE);
        }
    }

    #[test]
    fn move_abs_and_motion_batches_exact() {
        let eids = [7u64, 16385u64];
        let mflags = [0x01u8, 0x0Bu8];
        let xyz = [
            1.5f32.to_bits(), 65.0f32.to_bits(), (-3.25f32).to_bits(),
            0.0f32.to_bits(), 128.0f32.to_bits(), 256.5f32.to_bits(),
        ];
        let rot = [15.0, 180.0, 270.0, -30.0, 45.0, 90.0];
        let mut out = vec![0u8; 128];
        let mut ends = [0i32; 2];
        let abs_len = unsafe {
            nukkit_net_encode_move_abs_batch(
                0x12,
                2,
                eids.as_ptr(),
                mflags.as_ptr(),
                xyz.as_ptr(),
                rot.as_ptr(),
                1,
                out.as_mut_ptr(),
                out.len() as i32,
                ends.as_mut_ptr(),
            )
        };
        // pkt0: len=18 (1+1+1+12+3), frame=1 -> 19; pkt1: len=20 (1+3+1+12+3), frame=1 -> 21; total=40
        assert_eq!(abs_len, 40);
        assert_eq!(ends, [19, 40]);
        assert_eq!(out[0], 18);
        assert_eq!(out[1], 0x12);
        assert_eq!(out[2], 7);
        assert_eq!(out[3], 0x01);

        let ticks = [0u64, 99999u64];
        for bucket in [0, 1] {
            let mot_len = unsafe {
                nukkit_net_encode_motion_batch(
                    0x28,
                    2,
                    eids.as_ptr(),
                    xyz.as_ptr(),
                    ticks.as_ptr(),
                    bucket,
                    1,
                    out.as_mut_ptr(),
                    out.len() as i32,
                    ends.as_mut_ptr(),
                )
            };
            assert!(mot_len > 0);
            if bucket == 0 {
                // pkt0: 1+1+12=14 (+1=15), pkt1: 1+3+12=16 (+1=17) => 32
                assert_eq!(mot_len, 32);
            } else {
                // pkt0: 14+1=15 (+1=16), pkt1: 16+3=19 (+1=20) => 36
                assert_eq!(mot_len, 36);
            }
        }
    }

    #[test]
    fn entity_metadata_encodes_all_eight_types_and_rejects_nbt_and_overflow() {
        let name_bytes = b"Zombie Boss";
        let kt = [
            0, 7,   // key 0: LONG (DATA_FLAGS = -1)
            2, 2,   // key 2: INT (variant = -5)
            4, 4,   // key 4: STRING ("Zombie Boss")
            7, 1,   // key 7: SHORT (air = 400)
            8, 0,   // key 8: BYTE (potion ambient = 1)
            38, 3,  // key 38: FLOAT (scale = 1.25f)
            54, 8,  // key 54: VECTOR3F (0.6, 1.95, 0.6)
            56, 6,  // key 56: POS (-10, 64, 250)
        ];
        let str_packed = (0i64 << 32) | (name_bytes.len() as i64);
        let vals = [
            -1i64,
            -5i64,
            str_packed,
            400i64,
            1i64,
            1.25f32.to_bits() as i64,
            0i64,
            0i64,
        ];
        let mut aux = [0i32; 8 * 3];
        aux[6 * 3] = 0.6f32.to_bits() as i32;
        aux[6 * 3 + 1] = 1.95f32.to_bits() as i32;
        aux[6 * 3 + 2] = 0.6f32.to_bits() as i32;
        aux[7 * 3] = -10;
        aux[7 * 3 + 1] = 64;
        aux[7 * 3 + 2] = 250;

        let mut out_v120 = [0u8; 256];
        let len_v120 = unsafe {
            nukkit_net_encode_entity_metadata(
                8,
                kt.as_ptr(),
                vals.as_ptr(),
                aux.as_ptr(),
                name_bytes.as_ptr(),
                name_bytes.len() as i32,
                0,
                out_v120.as_mut_ptr(),
                out_v120.len() as i32,
            )
        };
        assert!(len_v120 > 30);

        let mut out_v2168 = [0u8; 256];
        let len_v2168 = unsafe {
            nukkit_net_encode_entity_metadata(
                8,
                kt.as_ptr(),
                vals.as_ptr(),
                aux.as_ptr(),
                name_bytes.as_ptr(),
                name_bytes.len() as i32,
                1,
                out_v2168.as_mut_ptr(),
                out_v2168.len() as i32,
            )
        };
        // v1_26_40+ emits exactly 1 extra byte per entry -> +8 bytes
        assert_eq!(len_v2168, len_v120 + 8);
        assert_eq!(out_v120[0], 8);
        assert_eq!(out_v2168[0], 8);

        // Tight capacity check
        assert_eq!(
            unsafe {
                nukkit_net_encode_entity_metadata(
                    8,
                    kt.as_ptr(),
                    vals.as_ptr(),
                    aux.as_ptr(),
                    name_bytes.as_ptr(),
                    name_bytes.len() as i32,
                    1,
                    out_v2168.as_mut_ptr(),
                    len_v2168 - 1,
                )
            },
            ERR_INSUFFICIENT_SPACE
        );

        // DATA_TYPE_NBT (5) must return ERR_INVALID_ARG (-1) for clean Java fallback
        let nbt_kt = [10i32, 5i32];
        let nbt_val = [0i64];
        assert_eq!(
            unsafe {
                nukkit_net_encode_entity_metadata(
                    1,
                    nbt_kt.as_ptr(),
                    nbt_val.as_ptr(),
                    std::ptr::null(),
                    std::ptr::null(),
                    0,
                    1,
                    out_v2168.as_mut_ptr(),
                    out_v2168.len() as i32,
                )
            },
            ERR_INVALID_ARG
        );
    }

    #[test]
    fn decode_player_auth_input_pre2168_v2168_and_v2192_and_scan_varuint_batch() {
        let push_f32 = |b: &mut Vec<u8>, v: f32| b.extend_from_slice(&v.to_le_bytes());
        let push_uvar = |b: &mut Vec<u8>, mut v: u64| {
            while (v & !0x7F) != 0 {
                b.push(((v as u8) & 0x7F) | 0x80);
                v >>= 7;
            }
            b.push(v as u8);
        };

        // 1. v2192+ (1.26.60) movement packet with vehicle rotation & predicted vehicle
        let mut pkt = Vec::new();
        for f in [12.5f32, -90.25, 100.5, 65.62, -240.125, 0.5, 1.0, -88.0] {
            push_f32(&mut pkt, f);
        }
        // v2192 flags: count = 2, ordinals = [6 (JUMPING), 70 (high word bit 6)]
        push_uvar(&mut pkt, 2);
        push_uvar(&mut pkt, zigzag32(6) as u64);
        push_uvar(&mut pkt, zigzag32(70) as u64);
        // inputMode = 1 (MOUSE), playMode = 0 (NORMAL), interactionModel = zigzag(1 = CROSSHAIR)
        push_uvar(&mut pkt, 1);
        push_uvar(&mut pkt, 0);
        push_uvar(&mut pkt, zigzag32(1) as u64);
        // interactRotation (v1_21_40+)
        push_f32(&mut pkt, 11.0);
        push_f32(&mut pkt, -89.0);
        // tick + deltaXYZ
        push_uvar(&mut pkt, 123456);
        for f in [0.1f32, -0.0784, 0.2] {
            push_f32(&mut pkt, f);
        }
        // v2192 single-bool optional sections: itemTx=0, stackReq=0, blockActions=0, vehicleRot=1, predVehicle=1
        pkt.extend_from_slice(&[0, 0, 0, 1]);
        push_f32(&mut pkt, 3.5);
        push_f32(&mut pkt, 45.0);
        pkt.push(1);
        push_uvar(&mut pkt, zigzag64(-777));
        // analogMoveXY, cameraOrientXYZ, rawMoveXY
        push_f32(&mut pkt, 0.25);
        push_f32(&mut pkt, 0.75);
        for f in [0.0f32, 0.0, 1.0] {
            push_f32(&mut pkt, f);
        }
        push_f32(&mut pkt, 0.0);
        push_f32(&mut pkt, 1.0);

        let flags_v2192 = PF_AUTH_V1_19_0_29
            | PF_AUTH_V1_19_70_24
            | PF_AUTH_V1_20_60
            | PF_AUTH_V1_20_70
            | PF_AUTH_V1_21_40
            | PF_AUTH_V1_21_50
            | PF_AUTH_V2168
            | PF_AUTH_V2192;

        // Wrap 2 packets (0x90 = 144 PlayerAuthInput, 0x138 = 312 > 255 multi-byte header with subclient bits)
        // using `nukkit_net_frame_varuint_slices` and scan + batch-decode them!
        let mut raw_frames = Vec::new();
        let mut p1 = vec![0x90u8, 0x01u8];
        p1.extend_from_slice(&pkt);
        let p2_hdr = (2 << 12) | (1 << 10) | 312u32;
        let mut p2 = Vec::new();
        push_uvar(&mut p2, p2_hdr as u64);
        p2.extend_from_slice(&[0xAA, 0xBB, 0xCC]);
        let off0 = 0i32;
        let len0 = p1.len() as i32;
        raw_frames.extend_from_slice(&p1);
        let off1 = raw_frames.len() as i32;
        let len1 = p2.len() as i32;
        raw_frames.extend_from_slice(&p2);

        let offsets = [off0, off1];
        let lengths = [len0, len1];
        let mut batch = vec![0xEEu8; 5]; // 5-byte prefix to verify non-zero src_off
        let prefix_len = batch.len();
        batch.resize(prefix_len + raw_frames.len() + 16, 0);
        let batch_len = unsafe {
            nukkit_net_frame_varuint_slices(
                raw_frames.as_ptr(),
                raw_frames.len() as i32,
                offsets.as_ptr(),
                lengths.as_ptr(),
                2,
                batch.as_mut_ptr().add(prefix_len),
                (batch.len() - prefix_len) as i32,
            )
        };
        assert!(batch_len > 0);

        let mut quads = [0i32; 8];
        let n_pkts = unsafe {
            nukkit_net_scan_varuint_batch(
                batch.as_ptr(),
                prefix_len as i32,
                batch_len,
                16,
                quads.as_mut_ptr(),
            )
        };
        assert_eq!(n_pkts, 2);
        assert_eq!(quads[3], 144);
        assert_eq!(&batch[quads[1] as usize..quads[2] as usize], pkt.as_slice());
        assert_eq!(quads[7], 312);
        assert_eq!(&batch[quads[5] as usize..quads[6] as usize], &[0xAA, 0xBB, 0xCC]);

        let ranges = [quads[1], quads[2]];
        let mut fbits = [0i32; 25];
        let mut longs = [0i64; 4];
        let mut ints5 = [0i32; 5];
        let fast_cnt = unsafe {
            nukkit_net_decode_player_auth_input_batch(
                batch.as_ptr(),
                batch.len() as i32,
                1,
                ranges.as_ptr(),
                flags_v2192,
                80,
                (1u64 << 34) | (1u64 << 35) | (1u64 << 36),
                1u64 << 44,
                fbits.as_mut_ptr(),
                longs.as_mut_ptr(),
                ints5.as_mut_ptr(),
            )
        };
        assert_eq!(fast_cnt, 1);
        assert_eq!(ints5[0] as usize, pkt.len());
        assert_eq!(f32::from_bits(fbits[0] as u32), 12.5);
        assert_eq!(f32::from_bits(fbits[2] as u32), 100.5);
        assert_eq!(f32::from_bits(fbits[16] as u32), 3.5);
        assert_eq!(f32::from_bits(fbits[24] as u32), 1.0);
        assert_eq!(longs[0] as u64, 1u64 << 6);
        assert_eq!(longs[1] as u64, 1u64 << (70 - 64));
        assert_eq!(longs[2], 123456);
        assert_eq!(longs[3], -777);
        assert_eq!(ints5[2], 1);
        assert_eq!(ints5[3], 0);
        assert_eq!(ints5[4], 1);
        assert_ne!(ints5[1] & OUT_AUTH_HAS_VEHICLE_ROT, 0);
        assert_ne!(ints5[1] & OUT_AUTH_HAS_PREDICTED_VEHICLE, 0);
        assert_ne!(ints5[1] & OUT_AUTH_HAS_RAW_MOVE, 0);
    }
}
