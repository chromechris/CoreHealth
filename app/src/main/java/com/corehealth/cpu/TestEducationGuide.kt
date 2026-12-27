package com.corehealth.cpu

object TestEducationGuide {

    data class GuideContent(
        val plainEnglishTitle: String,
        val whatItDoes: String,
        val whyItMatters: String,
        val previewSubChecks: List<Pair<String, String>>,
        val passedMeaning: String,
        val warningMeaning: String,
        val failedMeaning: String,
        val abortedMeaning: String,
        val tipWhenIssues: String
    )

    fun forTest(testId: String): GuideContent = when (testId) {
        "alu" -> GuideContent(
            plainEnglishTitle = "Basic Math & Logic Accuracy",
            whatItDoes = "Think of this as checking your phone's calculator millions of times per second. It runs tricky whole-number math, bit shifts, and division on every CPU core twice in a row and checks that every answer matches a known-good reference.",
            whyItMatters = "Almost every app—scrolling, banking, texting, photos—relies on accurate whole-number math. Even rare math mistakes can cause random app crashes, frozen screens, or corrupted files.",
            previewSubChecks = listOf(
                "Seed Pattern A (Bitwise & Rotate)" to "Tests shifts, rotations, and mixing math with the first reference seed.",
                "Seed Pattern B (Multiply & Integer Div)" to "Exercises integer division paths, which are sensitive to weak logic gates.",
                "Back-to-Back Repeatability" to "Runs every calculation twice in a row to catch intermittent glitches."
            ),
            passedMeaning = "Every single calculation matched the exact expected answer across all CPU cores with zero mistakes. Your core integer math hardware is rock-solid.",
            warningMeaning = "Minor anomalies appeared during integer math checks. Try restarting your phone and re-running while it is cool.",
            failedMeaning = "One or more CPU cores returned the wrong answer to simple, deterministic math. This is a strong sign of hardware instability (aging silicon, heat, or faulty voltage).",
            abortedMeaning = "The test was stopped before finishing.",
            tipWhenIssues = "Let your phone cool down, reboot, close background apps, and re-test. If errors keep coming back, consider backing up your data and contacting manufacturer support."
        )

        "fpu" -> GuideContent(
            plainEnglishTitle = "Decimal & Scientific Math Accuracy",
            whatItDoes = "Checks your phone's ability to handle decimals, angles (sin/cos), and square roots accurately using 64-bit precision. It uses a technique called Kahan summation to spot even microscopic rounding drift.",
            whyItMatters = "Camera processing, GPS navigation, 3D games, audio effects, and on-device AI all depend heavily on precise decimal calculations.",
            previewSubChecks = listOf(
                "NaN / Infinity Guard" to "Ensures trig and square-root results stay valid finite numbers.",
                "Kahan Summation Drift Check" to "Checks whether tiny rounding errors creep beyond safe mathematical limits."
            ),
            passedMeaning = "Your floating-point math unit stayed mathematically exact across every core with virtually zero rounding drift.",
            warningMeaning = "Slight precision drift was seen—worth re-checking after a cooldown and reboot.",
            failedMeaning = "A core produced 'NaN' (Not a Number) or drifted beyond allowed precision. That points to instability inside the floating-point math unit.",
            abortedMeaning = "The test was stopped before finishing.",
            tipWhenIssues = "Re-run when the phone is cool and unplugged. Persistent FPU errors usually indicate a real hardware issue."
        )

        "mem" -> GuideContent(
            plainEnglishTitle = "Memory & Cache Reliability + Speed",
            whatItDoes = "Writes special checkerboard and alternating bit patterns across three sizes of memory—tiny ultra-fast L1 cache, medium L2/L3 cache, and a large slice of main RAM—then reads everything back to make sure not a single 0 turned into a 1 (or vice versa). It also measures how fast data moves (MB/s).",
            whyItMatters = "Your apps, photos, and messages temporarily live in RAM and cache before being saved. Bad memory causes sudden reboots, corrupted photos, or laggy multitasking.",
            previewSubChecks = listOf(
                "L1 Cache Walking-Bit (32 KB)" to "Tests the tiny ultra-fast scratchpad built right next to each CPU core.",
                "L2/L3 Cache Sweep (2 MB)" to "Verifies the shared cache memory that feeds apps quickly.",
                "Main RAM Patterns" to "Makes sure your phone's RAM remembers exact data without flipping bits.",
                "Sustained Memory Bandwidth" to "Measures combined read + write speed in MB/s."
            ),
            passedMeaning = "Every cache tier and main RAM block remembered exact bit patterns with zero flips, and memory bandwidth is healthy.",
            warningMeaning = "Memory data accuracy was perfect (0 bit flips), but read/write speed was lower than usual—often caused by background apps or Battery Saver.",
            failedMeaning = "At least one bit flipped inside cache or RAM while simply storing and reading it back. This is a serious hardware memory warning.",
            abortedMeaning = "The test was stopped before finishing.",
            tipWhenIssues = "If bandwidth is simply slow, close heavy apps and disable Battery Saver. If bit flips appear, back up your photos/files right away and re-test after rebooting."
        )

        "crypto" -> GuideContent(
            plainEnglishTitle = "Security & Encryption Engine Health",
            whatItDoes = "Locks (encrypts) and unlocks (decrypts) blocks of data using AES-256-GCM—the same bank-grade encryption Android uses to protect your device—then compares a SHA-256 fingerprint to prove the unlocked data matches byte-for-byte.",
            whyItMatters = "Modern phones use dedicated hardware inside the processor for encryption. Testing it verifies both your security engine's accuracy and its speed when opening encrypted apps, files, or secure websites.",
            previewSubChecks = listOf(
                "AES-256-GCM Encrypt & Decrypt" to "Tests full encrypted round-trips with authentication tags.",
                "SHA-256 Fingerprint Verification" to "Guarantees not a single bit changed during encryption or decryption."
            ),
            passedMeaning = "Every encrypted block decrypted cleanly back to its exact original bytes at solid speed. Your hardware crypto paths are healthy.",
            warningMeaning = "Encryption worked accurately, though throughput was lower than expected.",
            failedMeaning = "Decrypted data failed its fingerprint check or threw a crypto error. This could mean a hardware crypto fault or an OS security provider issue.",
            abortedMeaning = "The test was stopped before finishing.",
            tipWhenIssues = "Reboot and re-test. If failures persist, check for pending Android system updates or consider servicing the device."
        )

        "sdc" -> GuideContent(
            plainEnglishTitle = "Silent Data Corruption (Hidden Glitch) Probe",
            whatItDoes = "Inspired by research from Google & Meta data centers ('mercurial cores'), this test hunts for sneaky mistakes where a processor gives the wrong answer *without* crashing. It runs 64×64 matrix math with built-in checksums (ABFT), flips millions of 0s and 1s back-to-back, and sends sudden idle→full-speed pulses to briefly stress power delivery.",
            whyItMatters = "As chips age over years of heat and use, tiny timing margins shrink. A worn core may still pass normal tests yet occasionally produce subtle wrong answers—corrupting calculations, AI results, or app data silently.",
            previewSubChecks = listOf(
                "ABFT 64×64 Matrix Checksum" to "Uses built-in math checksums (like AI & scientific chips) to catch silent wrong answers.",
                "DMR High-Toggle Switching" to "Alternates 0101… / 1010… bit patterns twice per core to stress transistors.",
                "di/dt Voltage-Droop Pulses" to "Rapid idle → 100% load → idle spikes expose borderline worn cores."
            ),
            passedMeaning = "Zero silent glitches detected—even under rapid power spikes and extreme bit-toggling. Your chip's timing margins look healthy.",
            warningMeaning = "Most checks passed, with mild irregularity—worth re-testing once cool.",
            failedMeaning = "Silent Data Corruption (SDC) was caught! A calculation returned the wrong answer without crashing the app, which strongly hints at aging/damaged silicon or unstable power.",
            abortedMeaning = "The test was stopped before finishing.",
            tipWhenIssues = "Unplug the charger, let the phone cool completely, reboot, and re-run. If SDC repeats, back up important data—hardware may be failing."
        )

        "micro" -> GuideContent(
            plainEnglishTitle = "Decision Prediction & Memory Wait Time",
            whatItDoes = "Runs two clever checks on how smartly the CPU's inner architecture responds: (1) compares predictable vs random 'if' decisions to measure branch misprediction cost, and (2) jumps through a randomly shuffled chain in memory so the CPU can't cheat by guessing ahead—revealing true memory wait time in nanoseconds per hop.",
            whyItMatters = "Real apps constantly jump around unpredictably in memory and make millions of tiny decisions. Lower memory latency (ns/hop) makes everyday navigation, browsing, and app logic feel instant.",
            previewSubChecks = listOf(
                "Branch Misprediction Penalty" to "Shows how fast the CPU recovers when it guesses an 'if' decision wrong.",
                "Random Pointer-Chase Latency" to "Measures true memory wait time — lower ns/hop means snappier app logic."
            ),
            passedMeaning = "Your processor handles unpredictable decisions and memory lookups efficiently with healthy latency.",
            warningMeaning = "Memory hop latency was slower than typical—usually caused by low power mode, thermal throttling, or heavy background memory traffic.",
            failedMeaning = "Severe latency slowdown detected while walking memory.",
            abortedMeaning = "The test was stopped before finishing.",
            tipWhenIssues = "Close heavy background apps and turn off Battery Saver, then re-test to see if latency improves."
        )

        "dvfs" -> GuideContent(
            plainEnglishTitle = "Wake-Up & Speed-Boost Responsiveness",
            whatItDoes = "Lets the CPU rest briefly, then wakes it up with sudden short bursts of work—measuring how quickly your phone's automatic speed controller (DVFS governor) ramps from low idle power up to peak boost speed.",
            whyItMatters = "When you tap an app icon or swipe the screen, the CPU has to boost speed almost instantly. A sluggish ramp makes a phone feel hesitant or laggy even if its peak benchmark score looks fine.",
            previewSubChecks = listOf(
                "Cold-to-Boost 1st Pulse" to "Reflects how quickly your phone wakes up when you tap a button or open an app.",
                "Peak Pulse Speed" to "Shows top short-burst speed once the clock governor has ramped up.",
                "Pulse-to-Pulse Consistency" to "Consistent pulses mean steady responsiveness without sluggish wake-ups."
            ),
            passedMeaning = "Your processor ramps up to peak speed swiftly right out of idle—great for snappy taps, scrolling, and app launches.",
            warningMeaning = "Boost ramp-up was noticeably sluggish. Battery Saver, high heat, aggressive OEM power-saving modes, or a weak battery can hold back instant boost clocks.",
            failedMeaning = "The CPU struggled to ramp speed out of idle.",
            abortedMeaning = "The test was stopped before finishing.",
            tipWhenIssues = "Check that Battery Saver / Power Saving Mode is turned off and the phone isn't hot or low on battery."
        )

        "latency" -> GuideContent(
            plainEnglishTitle = "Smoothness & Micro-Stutter Check",
            whatItDoes = "Runs 240 identical bite-sized CPU tasks in a row and times each one down to the microsecond. It looks at the typical time (p50 median), the slow 5% (p95), and the slowest 1% (p99)—because average speed hides annoying little hitches!",
            whyItMatters = "Two phones can have the same average speed, yet one feels buttery smooth and the other stutters while scrolling. Low p99 tail latency means fewer dropped frames and glitches.",
            previewSubChecks = listOf(
                "Median Response (p50)" to "Half of all tasks finished faster than this number.",
                "Heavy Load Tail (p95)" to "95% of tasks finished faster than this.",
                "Worst-Case Stutter (p99)" to "Spikes here are what you feel as micro-stutters while scrolling or gaming."
            ),
            passedMeaning = "Task timing stayed very tight and predictable—your processor delivers smooth, jitter-free responsiveness.",
            warningMeaning = "Noticeable spikes showed up in the slowest 1% of tasks. On phones (especially emulators or busy devices), this often comes from background apps, memory cleanup (GC), or sudden clock drops.",
            failedMeaning = "Extreme stalls occurred during tiny fixed workloads.",
            abortedMeaning = "The test was stopped before finishing.",
            tipWhenIssues = "Close background apps and avoid interacting with the screen during the test for the cleanest jitter reading."
        )

        "scale" -> GuideContent(
            plainEnglishTitle = "Single-Core vs Teamwork Speed",
            whatItDoes = "Times the exact same workload on 1 CPU core alone, then runs it across every core working together at the same time. The ratio (like 4.5× or 6.1×) shows how well all cores pitch in as a team.",
            whyItMatters = "Phone chips mix fast 'Performance' cores with smaller 'Efficiency' cores (big.LITTLE). If scaling is unexpectedly low, one or more cores may be asleep, throttled by heat, or bogged down by background apps.",
            previewSubChecks = listOf(
                "Single-Core Baseline (1 Thread)" to "Determines how snappy everyday single-task actions feel.",
                "All-Core Throughput" to "Determines speed during video exports, gaming, and heavy multitasking.",
                "Parallel Scaling Ratio" to "Compares team speedup against your chip's core count."
            ),
            passedMeaning = "All cores scaled together cleanly—great teamwork across performance and efficiency clusters.",
            warningMeaning = "Multi-core speedup was slightly below expected for your core count. Background tasks or thermal limits may have slowed some cores.",
            failedMeaning = "All-core speed barely beat single-core speed—strongly suggesting heavy throttling, Power Saving mode, or parked cores.",
            abortedMeaning = "The test was stopped before finishing.",
            tipWhenIssues = "Turn off Battery Saver, close background downloads/updates, and let the phone cool down before re-testing."
        )

        "stress" -> GuideContent(
            plainEnglishTitle = "Heat Endurance, Cooling & Battery Sag",
            whatItDoes = "Pushes all CPU cores steadily to see if speed drops as the phone warms up (thermal throttling), while sneaking in hidden error checks while hot. Afterward, it pauses and watches how fast the phone cools back down (°C/min). At the same time, it watches battery voltage to see if power sags under heavy load.",
            whyItMatters = "Phones have no cooling fans! This shows whether gaming, video recording, or navigation will stay smooth over time—and helps tell the difference between a hot/throttled CPU and an aging battery dragging the CPU down.",
            previewSubChecks = listOf(
                "Sustained Load Stability" to "Checks whether your phone stays fast or slows down when it heats up.",
                "Hot-Silicon SDC Re-Checks" to "Some failing chips only make math mistakes when warmed up under heavy load.",
                "Passive Cooldown Recovery" to "Shows how efficiently your phone sheds heat once a heavy app closes.",
                "Battery / PMIC Voltage Sag" to "An aging battery drops voltage under heavy load, forcing the CPU to slow down."
            ),
            passedMeaning = "Your phone maintained steady speed under sustained load, passed hot error checks, cooled effectively, and kept stable battery voltage.",
            warningMeaning = "Compute accuracy stayed safe, but you saw noticeable throttling, slow cooling, or higher battery voltage sag under sustained load.",
            failedMeaning = "Math/SDC errors appeared once the processor warmed up—a strong sign of heat-sensitive silicon or power instability.",
            abortedMeaning = "Safety protection stopped the test early because the phone reached a Critical thermal state or 48 °C battery temperature—keeping your device safe.",
            tipWhenIssues = "Take off thick cases, unplug fast charging while gaming, and let the phone rest in a cool spot. Heavy voltage sag often points to battery replacement rather than a bad CPU."
        )

        else -> GuideContent(
            plainEnglishTitle = "Processor Health Check",
            whatItDoes = "Runs targeted workloads to verify processor accuracy, speed, and stability.",
            whyItMatters = "Helps spot early signs of thermal throttling, aging silicon, or power delivery issues.",
            previewSubChecks = emptyList(),
            passedMeaning = "This check completed cleanly within healthy limits.",
            warningMeaning = "Results showed moderate slowdown or variance worth monitoring.",
            failedMeaning = "Errors were detected during this diagnostic check.",
            abortedMeaning = "This check was stopped early.",
            tipWhenIssues = "Let the phone cool down, reboot, and re-run."
        )
    }

    fun forDimension(dimKey: String): GuideContent = when (dimKey) {
        "integrity" -> GuideContent(
            plainEnglishTitle = "Silicon & SDC Integrity (30% of Score)",
            whatItDoes = "Combines every accuracy check: ALU integer math, FP64 decimal precision, March-C– L1/L2/DRAM bit verification, AES-256/SHA-256 crypto round-trips, ABFT matrix checksums, and di/dt Silent Data Corruption (SDC) probes.",
            whyItMatters = "Accuracy is the #1 sign of a healthy processor. A slower phone is annoying, but a chip that makes silent math mistakes can corrupt data or crash apps unpredictably.",
            previewSubChecks = emptyList(),
            passedMeaning = "100% accuracy—zero errors across every classic and novel integrity check.",
            warningMeaning = "Check which individual integrity test flagged an issue in Diagnostics.",
            failedMeaning = "One or more accuracy checks caught real data/math errors. Treat this seriously and re-test when cool.",
            abortedMeaning = "Not all checks finished.",
            tipWhenIssues = "Back up important data and re-test after cooling and rebooting."
        )
        "thermal" -> GuideContent(
            plainEnglishTitle = "Thermal & Cooldown Health (20% of Score)",
            whatItDoes = "Evaluates how well your phone holds steady speed during sustained load, Android's official thermal status & headroom API, and how quickly temperature drops during cooldown recovery.",
            whyItMatters = "Poor heat dissipation causes frame drops in games, dimming screens, slower charging, and faster long-term battery wear.",
            previewSubChecks = emptyList(),
            passedMeaning = "Minimal throttling and healthy passive cooling recovery.",
            warningMeaning = "Moderate throttling occurred as the device warmed up—very common in thin phones or thick cases.",
            failedMeaning = "Severe throttling or thermal safety cutoff was hit quickly.",
            abortedMeaning = "Stopped early to protect your phone from overheating.",
            tipWhenIssues = "Remove insulating cases and avoid running heavy tasks while fast-charging."
        )
        "latency" -> GuideContent(
            plainEnglishTitle = "Latency & DVFS Responsiveness (15% of Score)",
            whatItDoes = "Blends tail-latency smoothness (p99/p50 jitter ratio) with DVFS wake-up speed (how fast clocks boost from idle).",
            whyItMatters = "Directly reflects how 'snappy' and stutter-free your phone feels during real-world taps, scrolling, and app switching.",
            previewSubChecks = emptyList(),
            passedMeaning = "Fast boost response and tight, jitter-free timing.",
            warningMeaning = "Some lag spikes or slower boost ramp showed up—often due to background tasks or power-saving settings.",
            failedMeaning = "Frequent stalls or sluggish clock ramping detected.",
            abortedMeaning = "Not completed.",
            tipWhenIssues = "Disable Battery Saver and close background apps before re-testing."
        )
        "power" -> GuideContent(
            plainEnglishTitle = "Power / PMIC Stability (10% of Score)",
            whatItDoes = "Tracks how much battery voltage dips ('voltage sag') when all CPU cores sprint at full power, combined with Android's reported battery health status.",
            whyItMatters = "As lithium-ion batteries age, internal resistance rises. Under heavy load, voltage drops—forcing the processor to throttle or stutter even when the CPU silicon itself is perfectly healthy!",
            previewSubChecks = emptyList(),
            passedMeaning = "Stable power delivery with minimal voltage sag.",
            warningMeaning = "Moderate voltage sag under peak load—keep an eye on battery health over time.",
            failedMeaning = "Heavy voltage sag or unhealthy battery status reported—battery may be limiting CPU performance.",
            abortedMeaning = "Not completed.",
            tipWhenIssues = "Compare battery sag unplugged at 50–80% charge; if sag stays high, battery replacement often restores speed."
        )
        "scaling" -> GuideContent(
            plainEnglishTitle = "Multi-Core Scaling (15% of Score)",
            whatItDoes = "Measures how much faster all CPU cores are together compared to 1 core working alone (calibrated for big.LITTLE architectures).",
            whyItMatters = "Good scaling means games, camera processing, and multitasking can tap into all of your processor's power.",
            previewSubChecks = emptyList(),
            passedMeaning = "Strong parallel teamwork across performance and efficiency cores.",
            warningMeaning = "Slightly muted multi-core boost—check for Battery Saver or background load.",
            failedMeaning = "Cores did not scale well together.",
            abortedMeaning = "Not completed.",
            tipWhenIssues = "Ensure the phone isn't hot or in low-power mode."
        )
        "bandwidth" -> GuideContent(
            plainEnglishTitle = "Memory & Microarchitecture (10% of Score)",
            whatItDoes = "Rates sustained DRAM read/write bandwidth (MB/s), paired with random pointer-chase memory wait time and branch misprediction balance.",
            whyItMatters = "Fast memory keeps big apps, high-res photos, and AI models flowing smoothly into the CPU without waiting around.",
            previewSubChecks = emptyList(),
            passedMeaning = "Healthy memory bandwidth and low-latency access.",
            warningMeaning = "Bandwidth was lower than flagship norms (normal on budget/older LPDDR hardware or busy RAM).",
            failedMeaning = "Severely restricted memory speed.",
            abortedMeaning = "Not completed.",
            tipWhenIssues = "Close heavy background apps to free memory bus bandwidth."
        )
        else -> forTest("alu")
    }
}
