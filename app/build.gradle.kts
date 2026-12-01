import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Clave publishable y URL desde local.properties (no versionado). Nunca claves secretas.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// Versión de la app: la cambia scripts/publicar-version.ps1 al publicar
val version = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }

// Firma de publicación (no versionada). Sin ella, el APK de publicación queda sin firmar.
val signing = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// Firebase (push): se lee de app/google-services.json, que se descarga de la consola de Firebase y no se
// versiona. Si no está, la app compila igual y simplemente no tiene push.
@Suppress("UNCHECKED_CAST")
val firebase: Map<String, String> = run {
    val f = file("google-services.json")
    if (!f.exists()) return@run emptyMap()
    val json = groovy.json.JsonSlurper().parse(f) as Map<String, Any?>
    val project = json["project_info"] as Map<String, Any?>
    val client = (json["client"] as List<Map<String, Any?>>).firstOrNull {
        ((it["client_info"] as Map<String, Any?>)["android_client_info"] as Map<String, Any?>)["package_name"] == "com.sportpro.app"
    } ?: error("google-services.json no es de com.sportpro.app: en Firebase registra la app Android con ese nombre de paquete")
    mapOf(
        "APP_ID" to (client["client_info"] as Map<String, Any?>)["mobilesdk_app_id"].toString(),
        "API_KEY" to ((client["api_key"] as List<Map<String, Any?>>).first())["current_key"].toString(),
        "PROJECT_ID" to project["project_id"].toString(),
        "SENDER_ID" to project["project_number"].toString(),
    )
}

android {
    namespace = "com.sportpro.app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.sportpro.app"
        minSdk = 29
        targetSdk = 37
        versionCode = version.getProperty("VERSION_CODE").toInt()
        versionName = version.getProperty("VERSION_NAME")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "SUPABASE_URL", "\"${localProps.getProperty("SUPABASE_URL", "")}\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"${localProps.getProperty("SUPABASE_PUBLISHABLE_KEY", "")}\"")
        for (k in listOf("APP_ID", "API_KEY", "PROJECT_ID", "SENDER_ID")) {
            buildConfigField("String", "FIREBASE_$k", "\"${firebase[k].orEmpty()}\"")
        }
        // Dónde se publican las versiones (para las actualizaciones dentro de la app)
        buildConfigField("String", "UPDATE_BASE", "\"${providers.gradleProperty("updateBase").getOrElse("https://github.com/AldoRJ24/SportPro/releases")}\"")
        // Dirección de la página del árbitro publicada en Vercel (no es secreta)
        buildConfigField("String", "REFEREE_WEB_URL", "\"${localProps.getProperty("REFEREE_WEB_URL", "")}\"")
        // Los enlaces de publicaciones de esa página abren la app directamente
        manifestPlaceholders["webHost"] = Regex("^https://([^/]+)").find(localProps.getProperty("REFEREE_WEB_URL", "").trim())?.groupValues?.get(1) ?: "sportpro.invalid"
    }

    signingConfigs {
        if (signing.isNotEmpty()) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8: quita lo que no se usa de las bibliotecas. No cambia nombres ni toca el código propio
            // (ver proguard-rules.pro), así los errores se pueden leer
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signing.isNotEmpty()) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.auth)
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.realtime)
    implementation(libs.supabase.storage)
    implementation(libs.supabase.functions)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.zxing.core)
    implementation(libs.play.services.code.scanner)
    // Vidrio translúcido: desenfoca lo que pasa por detrás de las barras y hojas (estilo iOS)
    implementation(libs.haze)
    // Videos de las publicaciones: reproducir (exoplayer) y bajar la calidad (transformer + effect)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    // Notificaciones push
    implementation(libs.firebase.messaging)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}