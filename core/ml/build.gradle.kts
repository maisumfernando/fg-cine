plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.fgcine.core.ml"
}

dependencies {
    implementation(libs.tensorflow.lite)

    testImplementation(libs.junit)
}
