# CoreHealth

A native Kotlin Android app (API 26–36, tested up to Android 17 / API 37) for testing and monitoring smartphone processor (SoC) health completely offline — no root and no special permissions required.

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
```bash
./gradlew testDebugUnitTest assembleDebug
```
*(Or invoke your local Gradle 8.13 binary with `-p CoreHealth`.)*

Output APK: `app/build/outputs/apk/debug/app-debug.apk`
