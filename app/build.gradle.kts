plugins { id("com.android.application") version "9.3.3" }
android {
    namespace = "dev.atlas"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.atlas.viewer"
        minSdk = 24
        targetSdk = 36
        testInstrumentationRunner = "dev.atlas.GestureTest"
        versionCode = 1
        versionName = "1.0"
    }
    androidResources { noCompress += "glb" }
}

