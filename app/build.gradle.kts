plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val isPublic = project.hasProperty("public")
val code = (project.findProperty("verCode") as String?)?.toInt() ?: (System.currentTimeMillis() / 60000).toInt()
// Optional gitignored files; empty string means "upload not configured".
fun keystoreText(name: String) = rootProject.file("keystore/$name").takeIf { it.exists() }?.readText()?.trim() ?: ""
android {
    namespace = "app.ojapp"
    compileSdk = 34
    useLibrary("android.car")
    defaultConfig {
        applicationId = "app.ojapp"
        minSdk = 30
        targetSdk = 30
        versionCode = code
        versionName = "0.2.$code"
        // Public build (-Ppublic): no owner secrets in the APK.
        val uploadUrl = if (isPublic) "" else keystoreText("upload-url")
        val storeBase = if (isPublic) ((project.findProperty("storeBase") as String?) ?: "").removeSuffix("/") else uploadUrl.removeSuffix("/upload")
        buildConfigField("String", "UPLOAD_TOKEN", "\"${if (isPublic) "" else keystoreText("upload-token")}\"")
        buildConfigField("String", "UPLOAD_URL", "\"$uploadUrl\"")
        buildConfigField("String", "STORE_BASE", "\"$storeBase\"")
        buildConfigField("String", "PUBLIC_REPO", "\"${if (isPublic) (project.findProperty("publicRepo") as String?) ?: "" else ""}\"")
        buildConfigField("boolean", "PUBLIC", "$isPublic")
        manifestPlaceholders["ownerOnly"] = (!isPublic).toString()
    }
    signingConfigs {
        getByName("debug") {
            if (!isPublic) {
                storeFile = file("../keystore/ojapp-debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            } else {
                val ks = System.getenv("C5_KEYSTORE")?.takeIf { it.isNotEmpty() }
                if (ks != null) {
                    storeFile = file(ks)
                    storePassword = System.getenv("C5_KEYSTORE_PASSWORD")
                    keyAlias = System.getenv("C5_KEY_ALIAS")
                    keyPassword = System.getenv("C5_KEY_PASSWORD")
                } else {
                    // AGP would fall back to ~/.android/debug.keystore: refuse when that is the owner OTA key (byte compare only).
                    val owner = file("../keystore/ojapp-debug.keystore")
                    val dflt = File(System.getProperty("user.home"), ".android/debug.keystore")
                    if (owner.exists() && dflt.exists() && owner.readBytes().contentEquals(dflt.readBytes()))
                        throw GradleException("public build would be signed with the owner key: set C5_KEYSTORE")
                }
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    tasks.withType<Test> { systemProperty("user.language", "th") } // the Thai assertions; English tests set Locale themselves
    // Owner-reviewed data and its tests live outside the export (tools/export-allow.txt); the public build gets empty data.
    sourceSets {
        getByName("main").java.srcDir(if (isPublic) "src/publicData/java" else "../owner/main/java")
        if (!isPublic) getByName("test").java.srcDir("../owner/test/java")
        // OSM parking extract (tools/build-parking-osm.py, ODbL notice inside the file); built by hand, never downloaded here.
        if (!isPublic) getByName("main").assets.srcDir("../owner/main/assets")
    }
}
dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // android.jar org.json is a stub in unit tests (TripStore)
}
