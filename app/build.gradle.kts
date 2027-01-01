plugins { id("com.android.application") }

android {
    namespace = "com.jabir.dhikr"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.jabir.dhikr"
        minSdk = 26
        targetSdk = 34
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionCode = run
        versionName = "1.$run"
    }
    // The release key comes from the SIGNING_KEY secret on GitHub, never from this repo. The same key every
    // time means a new version installs over the old one and keeps the counts.
    val keyFile = System.getenv("SIGNING_FILE")
    if (!keyFile.isNullOrEmpty()) {
        signingConfigs {
            create("app") {
                storeFile = file(keyFile)
                storeType = "pkcs12"
                storePassword = System.getenv("SIGNING_PASSWORD")
                keyAlias = "dhikr"
                keyPassword = System.getenv("SIGNING_PASSWORD")
            }
        }
        buildTypes { getByName("release") { signingConfig = signingConfigs.getByName("app") } }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { checkReleaseBuilds = false }
}
