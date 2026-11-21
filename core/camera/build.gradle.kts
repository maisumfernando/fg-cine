plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.fgcine.core.camera"
}

dependencies {
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
