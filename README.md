# CoreHealth

A native Kotlin Android app (API 26–36, tested on Android 15 & Android 17) for testing and monitoring smartphone processor (SoC) health completely offline — no root and no special permissions required.

## Download & Install (Android)

> **Private Repository Note:** Because this repository is **private**, stay signed in to your GitHub account (`chromechris`) in your Android browser when opening the links below or downloading the repository ZIP.

### Direct APK Downloads (from Repository `apk/` Folder)
- **Recommended (Release APK, 1.68 MB, R8-shrunk):** [`apk/CoreHealth-v2.1.0-release.apk`](apk/CoreHealth-v2.1.0-release.apk)  
  [Open in GitHub](https://github.com/chromechris/CoreHealth/blob/main/apk/CoreHealth-v2.1.0-release.apk) · [Direct Download](https://github.com/chromechris/CoreHealth/raw/main/apk/CoreHealth-v2.1.0-release.apk)
- **Debug APK (5.81 MB, debuggable, `com.corehealth.cpu.debug`):** [`apk/CoreHealth-v2.1.0-debug.apk`](apk/CoreHealth-v2.1.0-debug.apk)  
  [Open in GitHub](https://github.com/chromechris/CoreHealth/blob/main/apk/CoreHealth-v2.1.0-debug.apk) · [Direct Download](https://github.com/chromechris/CoreHealth/raw/main/apk/CoreHealth-v2.1.0-debug.apk)

Both APKs are also included inside GitHub's **Code → Download ZIP**.

### GitHub Release Assets (`v2.1.0`)
- **Release Page:** https://github.com/chromechris/CoreHealth/releases/tag/v2.1.0
- [`CoreHealth-v2.1.0-release.apk`](https://github.com/chromechris/CoreHealth/releases/download/v2.1.0/CoreHealth-v2.1.0-release.apk) (1.68 MB — signed with debug keystore for sideloading)
- [`CoreHealth-v2.1.0-debug.apk`](https://github.com/chromechris/CoreHealth/releases/download/v2.1.0/CoreHealth-v2.1.0-debug.apk) (5.81 MB)
- [`CoreHealth-v2.1.0-release.aab`](https://github.com/chromechris/CoreHealth/releases/download/v2.1.0/CoreHealth-v2.1.0-release.aab) (2.44 MB — Android App Bundle; re-sign with your upload keystore before Play Store upload)

---

## Diagnostic Suite (10 Checks)

**Classic Verification**
1. **ALU & Integer Pipeline** — Bitwise, rotate, multiply, and integer-division checks against golden checksums across every core.
2. **FPU & Kahan Precision** — Double-precision trig/sqrt and compensated summation drift checks (`NaN`/`Inf` guard).
3. **March-C– Cache & DRAM** — Walking-bit, complement, checkerboard, and PRBS sweeps across L1 (32 KB), L2/L3 (2 MB), and DRAM (heap-aware 6–24 MB), plus sustained bandwidth (MB/s).
4. **AES-256-GCM & SHA-256 Crypto** — Round-trip hardware encryption/decryption and hash integrity verification.
5. **Multi-Core Scaling** — Single-core vs all-core compute efficiency ratio, calibrated for big.LITTLE / DynamIQ clusters.

**Modern & Novel Reliability / Aging Methods**
6. **SDC / Mercurial Core Probe** — Dual-Modular-Redundancy (DMR) high-toggle switching, Algorithm-Based Fault Tolerance (ABFT) 64×64 matrix checksums, and rapid `di/dt` idle→boost bursts.
7. **Branch & Pointer-Chase Latency** — Predictable vs random branch misprediction penalty and Fisher-Yates shuffled cyclic pointer chase (`ns/hop`).
8. **DVFS Step-Response** — Idle→boost transient pulse ramp latency (with ART JIT warm-up).
9. **Tail-Latency & Jitter** — Fixed-work micro-task timing (`p50`, `p95`, `p99`, `p99.9`, `CV%`, `p99/p50` tail ratio) with histogram visualization.
10. **Thermal Stress, Cooldown & PMIC Voltage Sag** — Sustained load with hot SDC re-checks, passive cooldown recovery rate (°C/min), `PowerManager` thermal headroom tracking, battery voltage sag (`ΔV`), and safety auto-stop (`Critical` thermal state or 48 °C battery).

## Features
- **Tap-to-Inspect Details & Plain-English Guides:** Tap any of the 10 tests, any sub-test inside the detail sheet, or any of the 6 score dimensions on Overview to see exact stats and jargon-free explanations.
- **6-Dimension Health Score (0–100):** Silicon & SDC Integrity (30%), Thermal & Cooldown (20%), Latency & DVFS (15%), Multi-Core Scaling (15%), Power / PMIC Stability (10%), and Memory & Microarch (10%).
- **Silicon Aging Drift Tracker:** Compares your latest run against your earliest saved baseline (`Δ Score`, `Δ 1C%`, `Δ Stability`, `Δ p99`, `Δ Voltage Sag`).
- **Real-Time Custom Canvas Charts:** Animated health gauge, live per-core clock bars, stress + cooldown curve, and p50/p95/p99 latency histogram.
- **Export / Share:** Share formatted plain-text diagnostic reports via Android's share sheet.

## Build & Test
GitHub Actions ([`.github/workflows/android-ci.yml`](.github/workflows/android-ci.yml)) automatically runs unit tests and builds Debug/Release APKs and the Release AAB on every push to `main`.

To build locally with Gradle 8.13 and JDK 17:
```bash
gradle testDebugUnitTest assembleDebug assembleRelease bundleRelease --no-daemon
```
*(Or via Android Studio / local wrapper once generated.)*
