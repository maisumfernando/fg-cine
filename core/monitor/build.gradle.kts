plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.fgcine.core.monitor"
}

dependencies {
    implementation(libs.androidx.core.ktx)

    testImplementation(libs.junit)
}
