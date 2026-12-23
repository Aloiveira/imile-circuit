plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "br.app.imilecircuit"
    compileSdk = 34
    defaultConfig {
        applicationId = "br.app.imilecircuit"
        minSdk = 30
        targetSdk = 34
        versionCode = 54
        versionName = "9.3"
    }
    // Assinatura FIXA: todas as versões saem com a mesma chave, então instalam por cima da anterior.
    // A chave é criada pelo GitHub com a senha do segredo PR_KS_PASS e fica criptografada em signing/.
    val ks = System.getenv("PR_KEYSTORE")
    if (ks != null) {
        signingConfigs {
            create("fixa") {
                storeFile = file(ks)
                storePassword = System.getenv("PR_KS_PASS")
                keyAlias = "packrota"
                keyPassword = System.getenv("PR_KS_PASS")
            }
        }
        buildTypes { getByName("debug") { signingConfig = signingConfigs.getByName("fixa") } }
    }
    // O app publicado não sai em modo de teste: o Android 16+ mostra um aviso por cima de cada tela dos apps nesse modo.
    // Só para testar no computador: -Pdepuravel.
    if (!project.hasProperty("depuravel")) buildTypes { getByName("debug") { isDebuggable = false } }
    lint { checkReleaseBuilds = false }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("androidx.core:core-ktx:1.13.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
