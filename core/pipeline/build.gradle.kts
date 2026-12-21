plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.fgcine.core.pipeline"
}

dependencies {
    implementation(libs.androidx.graphics.core)

    testImplementation(libs.junit)
}
