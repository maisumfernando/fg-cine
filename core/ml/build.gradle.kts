plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.fgcine.core.ml"
}

dependencies {
    implementation(libs.litert)

    testImplementation(libs.junit)
}
