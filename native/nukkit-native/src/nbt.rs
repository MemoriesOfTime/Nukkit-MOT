//! Zero-allocation binary Minecraft NBT transcoder & structural validator (`nbt.rs`).
//!
//! Directly converts single or concatenated binary NBT root tags across all three formats used by
//! Bedrock & Java worlds without constructing intermediate `CompoundTag` / `HashMap` / `String`
//! objects on the JVM heap:
//! - `FMT_LE = 0`: Bedrock LevelDB disk format (fixed-width Little-Endian integers, `u16 LE` UTF-8 lengths)
//! - `FMT_BE = 1`: Java / Anvil / GZip format (fixed-width Big-Endian integers, `u16 BE` UTF-8 lengths)
//! - `FMT_NETWORK = 2`: Bedrock Network wire format (LE `i16`/`f32`/`f64`, ZigZag `VarInt` for `TAG_Int`,
//!   array/list lengths, and `TAG_Int_Array` elements; ZigZag `VarLong` for `TAG_Long` and `TAG_Long_Array`
//!   elements; Unsigned `VarInt` for tag names and `TAG_String` UTF-8 byte lengths).

pub const FMT_LE: i32 = 0;
pub const FMT_BE: i32 = 1;
pub const FMT_NETWORK: i32 = 2;

pub const ERR_INVALID_ARG: i32 = -1;
pub const ERR_INSUFFICIENT_SPACE: i32 = -2;
pub const ERR_CORRUPT_NBT: i32 = -3;
pub const ERR_DEPTH_EXCEEDED: i32 = -4;
pub const ERR_STRING_TOO_LONG: i32 = -5;

const TAG_END: u8 = 0;
const TAG_BYTE: u8 = 1;
const TAG_SHORT: u8 = 2;
const TAG_INT: u8 = 3;
const TAG_LONG: u8 = 4;
const TAG_FLOAT: u8 = 5;
const TAG_DOUBLE: u8 = 6;
const TAG_BYTE_ARRAY: u8 = 7;
const TAG_STRING: u8 = 8;
const TAG_LIST: u8 = 9;
const TAG_COMPOUND: u8 = 10;
const TAG_INT_ARRAY: u8 = 11;
const TAG_LONG_ARRAY: u8 = 12;

#[inline(always)]
fn encode_zigzag32(v: i32) -> u32 {
    ((v << 1) ^ (v >> 31)) as u32
}

#[inline(always)]
fn decode_zigzag32(v: u32) -> i32 {
    ((v >> 1) as i32) ^ -((v & 1) as i32)
}

#[inline(always)]
fn encode_zigzag64(v: i64) -> u64 {
    ((v << 1) ^ (v >> 63)) as u64
}

#[inline(always)]
fn decode_zigzag64(v: u64) -> i64 {
    ((v >> 1) as i64) ^ -((v & 1) as i64)
}

#[inline(always)]
fn read_u8(src: &[u8], pos: &mut usize) -> Result<u8, i32> {
    if *pos >= src.len() {
        return Err(ERR_CORRUPT_NBT);
    }
    let b = unsafe { *src.get_unchecked(*pos) };
    *pos += 1;
    Ok(b)
}

#[inline(always)]
fn write_u8(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: u8) -> Result<(), i32> {
    if let Some(out) = dst.as_deref_mut() {
        if *pos >= out.len() {
            return Err(ERR_INSUFFICIENT_SPACE);
        }
        unsafe {
            *out.get_unchecked_mut(*pos) = v;
        }
    }
    *pos = pos.checked_add(1).ok_or(ERR_INSUFFICIENT_SPACE)?;
    Ok(())
}

#[inline(always)]
fn write_slice(dst: &mut Option<&mut [u8]>, pos: &mut usize, bytes: &[u8]) -> Result<(), i32> {
    let next = pos.checked_add(bytes.len()).ok_or(ERR_INSUFFICIENT_SPACE)?;
    if let Some(out) = dst.as_deref_mut() {
        if next > out.len() {
            return Err(ERR_INSUFFICIENT_SPACE);
        }
        out[*pos..next].copy_from_slice(bytes);
    }
    *pos = next;
    Ok(())
}

#[inline(always)]
fn read_unsigned_varint(src: &[u8], pos: &mut usize) -> Result<u64, i32> {
    let mut val = 0u64;
    for step in 0..5u32 {
        let b = read_u8(src, pos)?;
        val |= ((b & 0x7F) as u64) << (step * 7);
        if (b & 0x80) == 0 {
            return Ok(val);
        }
    }
    Err(ERR_CORRUPT_NBT)
}

#[inline(always)]
fn read_unsigned_varlong(src: &[u8], pos: &mut usize) -> Result<u64, i32> {
    let mut val = 0u64;
    for step in 0..10u32 {
        let b = read_u8(src, pos)?;
        val |= ((b & 0x7F) as u64) << (step * 7);
        if (b & 0x80) == 0 {
            return Ok(val);
        }
    }
    Err(ERR_CORRUPT_NBT)
}

#[inline(always)]
fn write_unsigned_varint(dst: &mut Option<&mut [u8]>, pos: &mut usize, mut v: u32) -> Result<(), i32> {
    while (v & !0x7Fu32) != 0 {
        write_u8(dst, pos, ((v as u8) & 0x7F) | 0x80)?;
        v >>= 7;
    }
    write_u8(dst, pos, v as u8)
}

#[inline(always)]
fn write_unsigned_varlong(dst: &mut Option<&mut [u8]>, pos: &mut usize, mut v: u64) -> Result<(), i32> {
    while (v & !0x7Fu64) != 0 {
        write_u8(dst, pos, ((v as u8) & 0x7F) | 0x80)?;
        v >>= 7;
    }
    write_u8(dst, pos, v as u8)
}

#[inline(always)]
fn read_i16(src: &[u8], pos: &mut usize, fmt: i32) -> Result<i16, i32> {
    if src.len().saturating_sub(*pos) < 2 {
        return Err(ERR_CORRUPT_NBT);
    }
    let b0 = src[*pos];
    let b1 = src[*pos + 1];
    *pos += 2;
    Ok(if fmt == FMT_BE {
        i16::from_be_bytes([b0, b1])
    } else {
        i16::from_le_bytes([b0, b1])
    })
}

#[inline(always)]
fn write_i16(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: i16, fmt: i32) -> Result<(), i32> {
    let bytes = if fmt == FMT_BE {
        v.to_be_bytes()
    } else {
        v.to_le_bytes()
    };
    write_slice(dst, pos, &bytes)
}

#[inline(always)]
fn read_fixed_u32(src: &[u8], pos: &mut usize, fmt: i32) -> Result<u32, i32> {
    if src.len().saturating_sub(*pos) < 4 {
        return Err(ERR_CORRUPT_NBT);
    }
    let mut b = [0u8; 4];
    b.copy_from_slice(&src[*pos..*pos + 4]);
    *pos += 4;
    Ok(if fmt == FMT_BE {
        u32::from_be_bytes(b)
    } else {
        u32::from_le_bytes(b)
    })
}

#[inline(always)]
fn write_fixed_u32(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: u32, fmt: i32) -> Result<(), i32> {
    let bytes = if fmt == FMT_BE {
        v.to_be_bytes()
    } else {
        v.to_le_bytes()
    };
    write_slice(dst, pos, &bytes)
}

#[inline(always)]
fn read_fixed_u64(src: &[u8], pos: &mut usize, fmt: i32) -> Result<u64, i32> {
    if src.len().saturating_sub(*pos) < 8 {
        return Err(ERR_CORRUPT_NBT);
    }
    let mut b = [0u8; 8];
    b.copy_from_slice(&src[*pos..*pos + 8]);
    *pos += 8;
    Ok(if fmt == FMT_BE {
        u64::from_be_bytes(b)
    } else {
        u64::from_le_bytes(b)
    })
}

#[inline(always)]
fn write_fixed_u64(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: u64, fmt: i32) -> Result<(), i32> {
    let bytes = if fmt == FMT_BE {
        v.to_be_bytes()
    } else {
        v.to_le_bytes()
    };
    write_slice(dst, pos, &bytes)
}

#[inline(always)]
fn read_nbt_int(src: &[u8], pos: &mut usize, fmt: i32) -> Result<i32, i32> {
    if fmt == FMT_NETWORK {
        let raw = read_unsigned_varint(src, pos)?;
        Ok(decode_zigzag32(raw as u32))
    } else {
        Ok(read_fixed_u32(src, pos, fmt)? as i32)
    }
}

#[inline(always)]
fn write_nbt_int(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: i32, fmt: i32) -> Result<(), i32> {
    if fmt == FMT_NETWORK {
        write_unsigned_varint(dst, pos, encode_zigzag32(v))
    } else {
        write_fixed_u32(dst, pos, v as u32, fmt)
    }
}

#[inline(always)]
fn read_nbt_long(src: &[u8], pos: &mut usize, fmt: i32) -> Result<i64, i32> {
    if fmt == FMT_NETWORK {
        let raw = read_unsigned_varlong(src, pos)?;
        Ok(decode_zigzag64(raw))
    } else {
        Ok(read_fixed_u64(src, pos, fmt)? as i64)
    }
}

#[inline(always)]
fn write_nbt_long(dst: &mut Option<&mut [u8]>, pos: &mut usize, v: i64, fmt: i32) -> Result<(), i32> {
    if fmt == FMT_NETWORK {
        write_unsigned_varlong(dst, pos, encode_zigzag64(v))
    } else {
        write_fixed_u64(dst, pos, v as u64, fmt)
    }
}

#[inline(always)]
fn transcode_utf(
    src: &[u8],
    rpos: &mut usize,
    src_fmt: i32,
    dst: &mut Option<&mut [u8]>,
    wpos: &mut usize,
    dst_fmt: i32,
) -> Result<(), i32> {
    let str_len: usize = if src_fmt == FMT_NETWORK {
        let raw = read_unsigned_varint(src, rpos)?;
        if raw > (i32::MAX as u64) {
            return Err(ERR_CORRUPT_NBT);
        }
        raw as usize
    } else {
        (read_i16(src, rpos, src_fmt)? as u16) as usize
    };
    if src.len().saturating_sub(*rpos) < str_len {
        return Err(ERR_CORRUPT_NBT);
    }
    let payload = &src[*rpos..*rpos + str_len];
    *rpos += str_len;

    if dst_fmt == FMT_NETWORK {
        write_unsigned_varint(dst, wpos, str_len as u32)?;
    } else {
        if str_len > (u16::MAX as usize) {
            return Err(ERR_STRING_TOO_LONG);
        }
        write_i16(dst, wpos, str_len as u16 as i16, dst_fmt)?;
    }
    if str_len > 0 {
        write_slice(dst, wpos, payload)?;
    }
    Ok(())
}

fn transcode_payload(
    tag_type: u8,
    src: &[u8],
    rpos: &mut usize,
    src_fmt: i32,
    dst: &mut Option<&mut [u8]>,
    wpos: &mut usize,
    dst_fmt: i32,
    depth: usize,
    max_depth: usize,
) -> Result<(), i32> {
    if depth > max_depth {
        return Err(ERR_DEPTH_EXCEEDED);
    }
    match tag_type {
        TAG_END => Ok(()),
        TAG_BYTE => {
            let b = read_u8(src, rpos)?;
            write_u8(dst, wpos, b)
        }
        TAG_SHORT => {
            let v = read_i16(src, rpos, src_fmt)?;
            write_i16(dst, wpos, v, dst_fmt)
        }
        TAG_INT => {
            let v = read_nbt_int(src, rpos, src_fmt)?;
            write_nbt_int(dst, wpos, v, dst_fmt)
        }
        TAG_LONG => {
            let v = read_nbt_long(src, rpos, src_fmt)?;
            write_nbt_long(dst, wpos, v, dst_fmt)
        }
        TAG_FLOAT => {
            let bits = read_fixed_u32(src, rpos, src_fmt)?;
            write_fixed_u32(dst, wpos, bits, dst_fmt)
        }
        TAG_DOUBLE => {
            let bits = read_fixed_u64(src, rpos, src_fmt)?;
            write_fixed_u64(dst, wpos, bits, dst_fmt)
        }
        TAG_BYTE_ARRAY => {
            let len = read_nbt_int(src, rpos, src_fmt)?;
            if len < 0 {
                return Err(ERR_CORRUPT_NBT);
            }
            let len_u = len as usize;
            if src.len().saturating_sub(*rpos) < len_u {
                return Err(ERR_CORRUPT_NBT);
            }
            let slice = &src[*rpos..*rpos + len_u];
            *rpos += len_u;
            write_nbt_int(dst, wpos, len, dst_fmt)?;
            if len_u > 0 {
                write_slice(dst, wpos, slice)?;
            }
            Ok(())
        }
        TAG_STRING => transcode_utf(src, rpos, src_fmt, dst, wpos, dst_fmt),
        TAG_LIST => {
            let elem_type = read_u8(src, rpos)?;
            if elem_type > TAG_LONG_ARRAY {
                return Err(ERR_CORRUPT_NBT);
            }
            let count = read_nbt_int(src, rpos, src_fmt)?;
            if count < 0 || (count > 0 && elem_type == TAG_END) {
                return Err(ERR_CORRUPT_NBT);
            }
            write_u8(dst, wpos, elem_type)?;
            write_nbt_int(dst, wpos, count, dst_fmt)?;
            for _ in 0..(count as usize) {
                transcode_payload(
                    elem_type,
                    src,
                    rpos,
                    src_fmt,
                    dst,
                    wpos,
                    dst_fmt,
                    depth + 1,
                    max_depth,
                )?;
            }
            Ok(())
        }
        TAG_COMPOUND => {
            loop {
                let child_type = read_u8(src, rpos)?;
                if child_type == TAG_END {
                    write_u8(dst, wpos, TAG_END)?;
                    break;
                }
                if child_type > TAG_LONG_ARRAY {
                    return Err(ERR_CORRUPT_NBT);
                }
                write_u8(dst, wpos, child_type)?;
                transcode_utf(src, rpos, src_fmt, dst, wpos, dst_fmt)?;
                transcode_payload(
                    child_type,
                    src,
                    rpos,
                    src_fmt,
                    dst,
                    wpos,
                    dst_fmt,
                    depth + 1,
                    max_depth,
                )?;
            }
            Ok(())
        }
        TAG_INT_ARRAY => {
            let len = read_nbt_int(src, rpos, src_fmt)?;
            if len < 0 {
                return Err(ERR_CORRUPT_NBT);
            }
            let len_u = len as usize;
            if src_fmt != FMT_NETWORK && src.len().saturating_sub(*rpos) < len_u.saturating_mul(4) {
                return Err(ERR_CORRUPT_NBT);
            }
            write_nbt_int(dst, wpos, len, dst_fmt)?;
            if len_u > 0 && src_fmt != FMT_NETWORK && dst_fmt != FMT_NETWORK && src_fmt == dst_fmt {
                let byte_len = len_u * 4;
                let slice = &src[*rpos..*rpos + byte_len];
                *rpos += byte_len;
                write_slice(dst, wpos, slice)?;
            } else {
                for _ in 0..len_u {
                    let v = read_nbt_int(src, rpos, src_fmt)?;
                    write_nbt_int(dst, wpos, v, dst_fmt)?;
                }
            }
            Ok(())
        }
        TAG_LONG_ARRAY => {
            let len = read_nbt_int(src, rpos, src_fmt)?;
            if len < 0 {
                return Err(ERR_CORRUPT_NBT);
            }
            let len_u = len as usize;
            if src_fmt != FMT_NETWORK && src.len().saturating_sub(*rpos) < len_u.saturating_mul(8) {
                return Err(ERR_CORRUPT_NBT);
            }
            write_nbt_int(dst, wpos, len, dst_fmt)?;
            if len_u > 0 && src_fmt != FMT_NETWORK && dst_fmt != FMT_NETWORK && src_fmt == dst_fmt {
                let byte_len = len_u * 8;
                let slice = &src[*rpos..*rpos + byte_len];
                *rpos += byte_len;
                write_slice(dst, wpos, slice)?;
            } else {
                for _ in 0..len_u {
                    let v = read_nbt_long(src, rpos, src_fmt)?;
                    write_nbt_long(dst, wpos, v, dst_fmt)?;
                }
            }
            Ok(())
        }
        _ => Err(ERR_CORRUPT_NBT),
    }
}

/// Transcodes one or more concatenated named root NBT tags from `src_fmt` (`0=LE, 1=BE, 2=NETWORK`)
/// into `dst_fmt` (`0=LE, 1=BE, 2=NETWORK`) directly in binary with zero heap allocations.
///
/// - `allow_multi_root`: if `0`, transcodes a single named root tag and writes the consumed source
///   byte count into `*out_consumed_ptr` (if non-null). If non-zero, transcodes all concatenated
///   root `TAG_Compound` tags until `src_len` is exhausted (exact match for LevelDB tile/entity blobs
///   and `NetworkChunkSerializer.serializeEntities`).
/// - `max_depth`: maximum nesting depth (`1..=512`, matching `Tag.readNamedTag` / `NBTOutputStream`).
/// - When `dst_ptr` is null and `dst_cap == 0`, validates `src` and returns the exact output byte length!
///
/// Returns output byte length `>= 0`, or negative `ERR_*` status code.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn nukkit_nbt_transcode(
    src_ptr: *const u8,
    src_len: i32,
    src_fmt: i32,
    dst_ptr: *mut u8,
    dst_cap: i32,
    dst_fmt: i32,
    allow_multi_root: i32,
    max_depth: i32,
    out_consumed_ptr: *mut i32,
) -> i32 {
    if src_len < 0
        || dst_cap < 0
        || !matches!(src_fmt, FMT_LE | FMT_BE | FMT_NETWORK)
        || !matches!(dst_fmt, FMT_LE | FMT_BE | FMT_NETWORK)
        || max_depth <= 0
        || max_depth > 512
        || (src_len > 0 && src_ptr.is_null())
        || (dst_cap > 0 && dst_ptr.is_null())
    {
        return ERR_INVALID_ARG;
    }
    if !dst_ptr.is_null() && !src_ptr.is_null() && (src_ptr as usize) == (dst_ptr as usize) {
        return ERR_INVALID_ARG;
    }
    if src_len == 0 {
        if !out_consumed_ptr.is_null() {
            unsafe {
                *out_consumed_ptr = 0;
            }
        }
        return if allow_multi_root != 0 { 0 } else { ERR_CORRUPT_NBT };
    }

    let src = unsafe { std::slice::from_raw_parts(src_ptr, src_len as usize) };
    let mut dst_opt = if dst_ptr.is_null() && dst_cap == 0 {
        None
    } else {
        Some(unsafe { std::slice::from_raw_parts_mut(dst_ptr, dst_cap as usize) })
    };

    let mut rpos = 0usize;
    let mut wpos = 0usize;
    let max_d = max_depth as usize;
    let multi = allow_multi_root != 0;

    loop {
        let root_type = match read_u8(src, &mut rpos) {
            Ok(t) => t,
            Err(e) => return e,
        };
        if root_type > TAG_LONG_ARRAY || (multi && root_type != TAG_COMPOUND) {
            return ERR_CORRUPT_NBT;
        }
        if let Err(e) = write_u8(&mut dst_opt, &mut wpos, root_type) {
            return e;
        }
        if root_type != TAG_END {
            if let Err(e) = transcode_utf(src, &mut rpos, src_fmt, &mut dst_opt, &mut wpos, dst_fmt) {
                return e;
            }
            if let Err(e) = transcode_payload(
                root_type,
                src,
                &mut rpos,
                src_fmt,
                &mut dst_opt,
                &mut wpos,
                dst_fmt,
                0,
                max_d,
            ) {
                return e;
            }
        }
        if !multi || rpos == src.len() {
            break;
        }
    }

    if !out_consumed_ptr.is_null() {
        unsafe {
            *out_consumed_ptr = rpos as i32;
        }
    }
    i32::try_from(wpos).unwrap_or(ERR_INSUFFICIENT_SPACE)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn transcode_all_12_tag_types_and_multi_root_across_le_be_network() {
        // Construct a rich Little-Endian root CompoundTag containing all tag types 1..=12 + nested compound & list!
        let mut le = Vec::<u8>::new();
        let push_name_le = |b: &mut Vec<u8>, s: &str| {
            b.extend_from_slice(&(s.len() as u16).to_le_bytes());
            b.extend_from_slice(s.as_bytes());
        };
        for tile_idx in 0..2i32 {
            le.push(TAG_COMPOUND);
            push_name_le(&mut le, "");

            // TAG_String "id" = "Chest"
            le.push(TAG_STRING);
            push_name_le(&mut le, "id");
            push_name_le(&mut le, "Chest");

            // TAG_Byte "b" = -5
            le.push(TAG_BYTE);
            push_name_le(&mut le, "b");
            le.push((-5i8) as u8);

            // TAG_Short "s" = -12345
            le.push(TAG_SHORT);
            push_name_le(&mut le, "s");
            le.extend_from_slice(&(-12345i16).to_le_bytes());

            // TAG_Int "x" = -1024 + tile_idx
            le.push(TAG_INT);
            push_name_le(&mut le, "x");
            le.extend_from_slice(&(-1024 + tile_idx).to_le_bytes());

            // TAG_Long "l" = -9876543210123
            le.push(TAG_LONG);
            push_name_le(&mut le, "l");
            le.extend_from_slice(&(-9876543210123i64).to_le_bytes());

            // TAG_Float "f" = 3.25
            le.push(TAG_FLOAT);
            push_name_le(&mut le, "f");
            le.extend_from_slice(&3.25f32.to_le_bytes());

            // TAG_Double "d" = -128.125
            le.push(TAG_DOUBLE);
            push_name_le(&mut le, "d");
            le.extend_from_slice(&(-128.125f64).to_le_bytes());

            // TAG_Byte_Array "ba" = [1, 2, 3, 255]
            le.push(TAG_BYTE_ARRAY);
            push_name_le(&mut le, "ba");
            le.extend_from_slice(&4i32.to_le_bytes());
            le.extend_from_slice(&[1, 2, 3, 255]);

            // TAG_Int_Array "ia" = [-1, 0, 100000]
            le.push(TAG_INT_ARRAY);
            push_name_le(&mut le, "ia");
            le.extend_from_slice(&3i32.to_le_bytes());
            for v in [-1i32, 0, 100000] {
                le.extend_from_slice(&v.to_le_bytes());
            }

            // TAG_Long_Array "la" = [i64::MIN, 42]
            le.push(TAG_LONG_ARRAY);
            push_name_le(&mut le, "la");
            le.extend_from_slice(&2i32.to_le_bytes());
            for v in [i64::MIN, 42i64] {
                le.extend_from_slice(&v.to_le_bytes());
            }

            // TAG_List "items" of 2 TAG_Compounds
            le.push(TAG_LIST);
            push_name_le(&mut le, "items");
            le.push(TAG_COMPOUND);
            le.extend_from_slice(&2i32.to_le_bytes());
            for slot in 0..2u8 {
                le.push(TAG_BYTE);
                push_name_le(&mut le, "Slot");
                le.push(slot);
                le.push(TAG_END);
            }

            le.push(TAG_END);
        }

        // Measure LE -> NETWORK exact size first (dst_ptr = null, dst_cap = 0)
        let mut consumed = 0i32;
        let measured_net_len = unsafe {
            nukkit_nbt_transcode(
                le.as_ptr(),
                le.len() as i32,
                FMT_LE,
                std::ptr::null_mut(),
                0,
                FMT_NETWORK,
                1,
                16,
                &mut consumed,
            )
        };
        assert!(measured_net_len > 0);
        assert_eq!(consumed as usize, le.len());

        let mut net_buf = vec![0u8; measured_net_len as usize];
        let written_net = unsafe {
            nukkit_nbt_transcode(
                le.as_ptr(),
                le.len() as i32,
                FMT_LE,
                net_buf.as_mut_ptr(),
                net_buf.len() as i32,
                FMT_NETWORK,
                1,
                16,
                std::ptr::null_mut(),
            )
        };
        assert_eq!(written_net, measured_net_len);

        // Transcode NETWORK -> BE -> LE and verify 100% byte-for-byte identity with original `le`!
        let mut be_buf = vec![0u8; le.len() * 2];
        let be_len = unsafe {
            nukkit_nbt_transcode(
                net_buf.as_ptr(),
                written_net,
                FMT_NETWORK,
                be_buf.as_mut_ptr(),
                be_buf.len() as i32,
                FMT_BE,
                1,
                16,
                std::ptr::null_mut(),
            )
        };
        assert_eq!(be_len as usize, le.len());

        let mut roundtrip_le = vec![0u8; le.len()];
        let rt_len = unsafe {
            nukkit_nbt_transcode(
                be_buf.as_ptr(),
                be_len,
                FMT_BE,
                roundtrip_le.as_mut_ptr(),
                roundtrip_le.len() as i32,
                FMT_LE,
                1,
                16,
                std::ptr::null_mut(),
            )
        };
        assert_eq!(rt_len as usize, le.len());
        assert_eq!(roundtrip_le, le);

        // Truncated input must return ERR_CORRUPT_NBT
        let bad = unsafe {
            nukkit_nbt_transcode(
                le.as_ptr(),
                (le.len() - 3) as i32,
                FMT_LE,
                std::ptr::null_mut(),
                0,
                FMT_NETWORK,
                1,
                16,
                std::ptr::null_mut(),
            )
        };
        assert_eq!(bad, ERR_CORRUPT_NBT);
    }
}
