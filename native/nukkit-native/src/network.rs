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
}
