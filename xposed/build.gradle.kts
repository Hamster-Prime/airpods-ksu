import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Properties
import javax.naming.ldap.LdapName

plugins {
    id("com.android.application")
}

// A debug/unit-test build does not require any publishing credentials. Never
// silently fall back to the Android debug keystore for a release variant.
val signingFile = rootProject.file("keystore.properties")
val credentials = Properties().apply {
    if (signingFile.isFile) signingFile.inputStream().use { load(it) }
}
val signingStore = credentials.getProperty("storeFile")?.takeIf { it.isNotBlank() }?.let { rootProject.file(it) }
val signingAlias = credentials.getProperty("keyAlias")
val signingStorePassword = credentials.getProperty("storePassword")
val signingKeyPassword = credentials.getProperty("keyPassword")
// Set from a separately retained PUBLIC certificate fingerprint; this is not a password.
val releaseCertPin = providers.environmentVariable("AIRPODS_RELEASE_CERT_SHA256")

val verifyXposedReleaseKey = tasks.register("verifyXposedReleaseKey") {
    doLast {
        val store = signingStore
        val alias = signingAlias
        val password = signingStorePassword
        if (store == null || !store.isFile || alias.isNullOrBlank() ||
            password.isNullOrEmpty() || signingKeyPassword.isNullOrEmpty()) {
            throw GradleException("Xposed release requires a complete private keystore.properties and release key. See BUILD.md.")
        }
        if (alias.equals("androiddebugkey", ignoreCase = true) ||
            store.canonicalFile.name.equals("debug.keystore", ignoreCase = true)) {
            throw GradleException("Refusing the Android debug key for Xposed release.")
        }
        val pin = releaseCertPin.orNull?.replace(":", "")?.lowercase().orEmpty()
        if (!pin.matches(Regex("[0-9a-f]{64}"))) {
            throw GradleException("Set AIRPODS_RELEASE_CERT_SHA256 to the trusted public release certificate SHA-256. See BUILD.md.")
        }
        val certificate = runCatching {
            val keys = KeyStore.getInstance(store, password.toCharArray())
            check(keys.isKeyEntry(alias))
            keys.getCertificate(alias) as X509Certificate
        }.getOrElse { throw GradleException("Cannot read the configured release signing entry; check your local configuration.") }
        if (LdapName(certificate.subjectX500Principal.name).rdns.any {
                it.type.equals("CN", true) && it.value.toString().equals("Android Debug", true)
            }) {
            throw GradleException("Refusing an Android debug certificate for Xposed release.")
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString("") { "%02x".format(it) }
        if (digest != pin) throw GradleException("Configured release key does not match AIRPODS_RELEASE_CERT_SHA256.")
    }
}

// Guard the artifact-producing tasks (also when called directly); leave
// compile/lint/unit-test tasks available on hosts without a signing key.
tasks.matching {
    it.name in setOf("validateSigningRelease", "packageRelease", "packageReleaseBundle", "signReleaseBundle", "assembleRelease", "bundleRelease")
}.configureEach { dependsOn(verifyXposedReleaseKey) }

android {
    namespace = "com.airpodsksu.xposed"
    compileSdk = 37

    defaultConfig {
        // Different package from the KSU companion app; do not run both at once
        // (two AAP sessions to the same AirPods would fight each other).
        applicationId = "com.airpodsksu.xposed"
        minSdk = 30
        targetSdk = 37
        versionCode = 6
        versionName = "0.5.0"
    }

    signingConfigs {
        create("release") {
            storeFile = signingStore
            storePassword = signingStorePassword
            keyAlias = signingAlias
            keyPassword = signingKeyPassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    // libxposed 现代 API，运行时由 LSPosed 提供。
    compileOnly("io.github.libxposed:api:102.0.0")
    testImplementation("junit:junit:4.13.2")
}
