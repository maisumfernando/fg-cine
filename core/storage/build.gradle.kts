plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.fgcine.core.storage"
}

dependencies {
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
