//! Nukkit-MOT Rust Native Acceleration Library (`ABI v13`).
//!
//! Designed for zero-copy JDK 22+ Foreign Function & Memory (FFM) calls using
//! `Linker.Option.critical(true)` where safe (short bounded buffer operations with no
//! callbacks or allocations that cross back into the JVM).

pub mod chunk;
pub mod crypto;
pub mod nbt;
pub mod network;
pub mod sim;
pub mod voxel;
pub mod worldgen;
pub mod zlib;

/// ABI version bumped whenever an exported C symbol signature changes.
pub const ABI_VERSION: i32 = 13;

/// Feature bitmask returned by `nukkit_native_features()`.
pub const FEAT_ZLIB: u64 = 1 << 0;
pub const FEAT_CRYPTO: u64 = 1 << 1;
pub const FEAT_CHUNK: u64 = 1 << 2;
pub const FEAT_WORLDGEN: u64 = 1 << 3;
pub const FEAT_SIM: u64 = 1 << 4;
pub const FEAT_NETWORK: u64 = 1 << 5;
pub const FEAT_NBT: u64 = 1 << 6;
pub const FEAT_VOXEL: u64 = 1 << 7;

#[unsafe(no_mangle)]
pub extern "C" fn nukkit_native_abi_version() -> i32 {
    ABI_VERSION
}

#[unsafe(no_mangle)]
pub extern "C" fn nukkit_native_features() -> u64 {
    FEAT_ZLIB
        | FEAT_CRYPTO
        | FEAT_CHUNK
        | FEAT_WORLDGEN
        | FEAT_SIM
        | FEAT_NETWORK
        | FEAT_NBT
        | FEAT_VOXEL
}

/// Returns a bitmask of detected hardware SIMD / crypto capabilities for diagnostics.
/// bit 0: x86 AVX2, bit 1: x86 AVX-512F, bit 2: x86 AES-NI, bit 3: x86 SHA-NI,
/// bit 4: x86 BMI2, bit 8: aarch64 NEON, bit 9: aarch64 AES, bit 10: aarch64 SHA2.
#[unsafe(no_mangle)]
pub extern "C" fn nukkit_native_cpu_caps() -> u64 {
    let mut caps = 0u64;
    #[cfg(any(target_arch = "x86", target_arch = "x86_64"))]
    {
        if std::arch::is_x86_feature_detected!("avx2") {
            caps |= 1 << 0;
        }
        if std::arch::is_x86_feature_detected!("avx512f") {
            caps |= 1 << 1;
        }
        if std::arch::is_x86_feature_detected!("aes") {
            caps |= 1 << 2;
        }
        if std::arch::is_x86_feature_detected!("sha") {
            caps |= 1 << 3;
        }
        if std::arch::is_x86_feature_detected!("bmi2") {
            caps |= 1 << 4;
        }
    }
    #[cfg(target_arch = "aarch64")]
    {
        if std::arch::is_aarch64_feature_detected!("neon") {
            caps |= 1 << 8;
        }
        if std::arch::is_aarch64_feature_detected!("aes") {
            caps |= 1 << 9;
        }
        if std::arch::is_aarch64_feature_detected!("sha2") {
            caps |= 1 << 10;
        }
    }
    caps
}
