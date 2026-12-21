plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(libs.junit)
}

tasks.test {
    systemProperty(
        "minituner.runBenchmark",
        System.getProperty("minituner.runBenchmark") ?: "false"
    )
    systemProperty(
        "minituner.benchmark.wavDir",
        System.getProperty("minituner.benchmark.wavDir") ?: ""
    )
}
