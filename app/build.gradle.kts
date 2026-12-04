import java.util.Base64
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    // Runtime Python dos addons Kodi (v1.1, Fase 0 — spike). Chaquopy 17.2.0.
    id("com.chaquo.python")
}

android {
    namespace   = "com.aotv.app"
    compileSdk  = 35
    defaultConfig {
        applicationId  = "com.aotv.app"
        // v1.1: Chaquopy >= 16 exige minSdk 24 (perde o Android 6.0).
        minSdk         = 24
        targetSdk      = 35
        versionCode    = 100
        versionName    = "1.54.0"
        // v1.22.1: arm64-v8a + armeabi-v7a (APK universal). O arm64-only
        // economizava ~20 MB, mas TVs Philco/Skyworth rodam Android 32 bits
        // (SoC ARMv8-A em modo 32 bits) e o instalador recusava o APK com
        // "não é compatível com sua TV" (INSTALL_FAILED_NO_MATCHING_ABIS).
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // Chave TMDB lida de gradle property (local.properties / ~/.gradle/gradle.properties),
        // fora do VCS. Sem ela, fica vazia e o usuário informa a própria chave em Configurações.
        val tmdbKey = (project.findProperty("TMDB_API_KEY") as String?) ?: ""
        buildConfigField("String", "TMDB_API_KEY", "\"$tmdbKey\"")
        // Trakt (trakt.tv/oauth/applications). Lido do local.properties, que não vai para o git.
        // Vazio deixa o Trakt desligado e escondido nas Configurações.
        val local = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        buildConfigField("String", "TRAKT_CLIENT_ID", "\"${local.getProperty("TRAKT_CLIENT_ID", "")}\"")
        buildConfigField("String", "TRAKT_CLIENT_SECRET", "\"${local.getProperty("TRAKT_CLIENT_SECRET", "")}\"")
    }
    // Assinatura de release com keystore próprio (fora do VCS).
    // keystore.properties vive um nível acima da raiz do projeto
    // (~/workspace/nuvio-kodi/aotv/keystore.properties) e NÃO vai para o git.
    // Sem ele, o release fica sem assinatura (o build gera APK não assinado).
    val keystoreProps = Properties().apply {
        rootProject.file("../keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    // Assinatura de DEBUG com keystore FIXO (app/debug.keystore, no repo).
    // Sem isso, cada run do GitHub Actions gera uma chave debug diferente
    // (runner efêmero) e o Android recusa instalar a nova versão por cima
    // da antiga (INSTALL_FAILED_UPDATE_INCOMPATIBLE) — o usuário precisa
    // desinstalar e perde os dados do app. A chave debug usa as credenciais
    // padrão do Android Studio (android/android); NÃO é a chave de release.
    // O binário não vai para o repo (o GitHub App não envia binário): vai o
    // Base64 em app/debug.keystore.b64, decodificado aqui quando falta o .keystore.
    val debugKeystoreFile = file("debug.keystore")
    if (!debugKeystoreFile.exists()) {
        val b64 = file("debug.keystore.b64")
        if (b64.exists()) {
            debugKeystoreFile.writeBytes(Base64.getDecoder().decode(b64.readText().trim()))
        }
    }
    // O AGP já cria uma SigningConfig "debug" por padrão; criar outra com
    // create("debug") quebra a configuração ("already exists") — por isso
    // se configura a existente com getByName.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    if (keystoreProps.containsKey("storeFile")) {
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Release assinado com o keystore próprio (aotv-release.keystore).
            if (keystoreProps.containsKey("storeFile")) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    lint {
        // AGP 8.7.0 (lint-tools 31.7.0) é binariamente incompatível com a Analysis API
        // do Kotlin 2.1.20 e crasha (IncompatibleClassChangeError) em vários detectores
        // UAST de Compose/LiveData durante o lint-vital, bloqueando o APK de release.
        // Solução definitiva (follow-up): subir o AGP para 8.8+/8.9+.
        disable += setOf(
            "NullSafeMutableLiveData", "FrequentlyChangingValue",
            "RememberInComposition", "AutoboxingStateCreation",
        )
        checkReleaseBuilds = false
        abortOnError = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Nativo do torrent comprimido no APK (sem isso o APK cresce uns 27 MB).
    // META-INF/INDEX.LIST: as libs do Google Drive (v1.20.0) trazem o arquivo
    // em 2 jars com conteúdo diferente — o merge aborta sem esta exclusão.
    // DEPENDENCIES/NOTICE/LICENSE: httpclient-4.5.14 e httpcore-4.4.16
    // (transitivas do Google API client) trazem os 3 com conteúdo diferente.
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/DEPENDENCIES"
            excludes += "META-INF/LICENSE"
            excludes += "META-INF/LICENSE.txt"
            excludes += "META-INF/NOTICE"
            excludes += "META-INF/NOTICE.txt"
        }
    }
}

// Runtime Python dos addons Kodi (v1.1, Fase 0 — spike). Chaquopy 17.2.0.
// Python 3.11 casa exato com o CPython 3.11 do Kodi Omega (xbmc.python 3.0.0).
// buildPython("python3.11") exige o Python 3.11 de build no CI — o passo
// actions/setup-python 3.11 no workflow (.github/workflows/build.yml) é do
// Davi via web; sem ele o build do CI falha (o python3 do runner é 3.12+).
chaquopy {
    defaultConfig {
        version = "3.11"
        buildPython("python3.11")
        pip {
            // Fase 1: requests (Vulgata + BrazucaPlay), beautifulsoup4
            // (Vulgata) e six (BrazucaPlay). kodi-six NÃO está no PyPI —
            // vai vendored (app/src/main/python/kodi_six.py). simplejson
            // não tem wheel Android — vai via shim p/ json (aotv_kodi.py).
            install("requests")
            install("beautifulsoup4")
            install("six")
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.tv:tv-foundation:1.0.0")
    implementation("androidx.tv:tv-material:1.0.0")

    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")

    implementation("androidx.navigation:navigation-compose:2.8.3")

    implementation("com.google.dagger:hilt-android:2.56.2")
    ksp("com.google.dagger:hilt-android-compiler:2.56.2")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")

    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    // DNS-over-HTTPS (Cloudflare 1.1.1.1): contorna bloqueio de DNS do provedor.
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("io.coil-kt:coil-compose:2.7.0")
    // Capa animada (GIF) das pastas das coleções, igual ao Nuvio. Mesma versão do Coil.
    implementation("io.coil-kt:coil-gif:2.7.0")
    // QR code da configuração de addon na TV (abre a página no celular).
    implementation("com.google.zxing:core:3.5.3")

    implementation("androidx.documentfile:documentfile:1.0.1") // M3U por arquivo (SAF) — v1.17.0

    // Sync via Google Drive (Lote 10, v1.20.0): Google Sign-In (OAuth com
    // client ID configurável, vazio por padrão — ver DriveSyncService) + API
    // REST do Drive. Coordenadas conferidas no Maven Central em 2026-11-15:
    // play-services-auth 21.3.0, google-api-client-android 2.9.2 e
    // google-api-services-drive v3-rev20261106-2.9.2 (par 2.9.2, mesma linha).
    // GsonFactory/AndroidHttp vêm transitivamente do google-api-client
    // (google-http-client-gson / google-http-client-android).
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("com.google.api-client:google-api-client-android:2.9.2")
    implementation("com.google.apis:google-api-services-drive:v3-rev20261106-2.9.2")

    // Alertas e gravações com o app fechado (Lote 13, v1.23.0): WorkManager.
    // Versão 2.10.0, estável, conferida no AndroidX em 2026-11-15. A estável
    // mais recente é a 2.12.0 (set/2026), mas a 2.10.0 é a provada com o
    // Kotlin 2.1.20 do projeto: a 2.12.0 pode trazer metadados Kotlin 2.2+
    // que o compilador 2.1.20 rejeita — o mesmo tipo de quebra que o
    // quickjs-kt 1.0.2 causou. minSdk 23 (o projeto é 24), compileSdk 35.
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    // Google Fonts (downloadable fonts via GMS)
    implementation("androidx.compose.ui:ui-text-google-fonts")

    // Trailer YouTube — player oficial (IFrame API) p/ trailers embeddáveis.
    implementation("com.pierfrancescosoffritti.androidyoutubeplayer:core:12.1.0")
    // Extração do stream do YouTube (toca trailers com EMBED BLOQUEADO no nosso ExoPlayer).
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.3")
    implementation("org.mozilla:rhino:1.7.14")   // deciframento de assinatura (JS) do YouTube
    implementation("org.jsoup:jsoup:1.17.2")
    // Motor JS dos plugins do Nuvio (QuickJS, mesmo lineage do Nuvio; async/await nativo,
    // bindings Kotlin). Rhino não parseia async/await (testado). Versão 1.0.0-alpha12
    // DE PROPÓSITO: o projeto usa Kotlin 2.1.20 e toda a linha 1.0.x estável foi
    // compilada com Kotlin 2.4 — o compilador 2.1.20 rejeita os metadados 2.4 e o
    // build quebra (derrubou a primeira v1.0.2). A alpha12 (Kotlin 2.0.0) tem a
    // mesma API usada pelo motor; a única falta é o timeout nativo de avaliação
    // (o timeout é aplicado na coroutine — ver PluginEngine).
    implementation("io.github.dokar3:quickjs-kt-android:1.0.0-alpha12")

    // Media3 (ExoPlayer HLS)
    implementation("androidx.media3:media3-exoplayer:1.6.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.6.0")
    implementation("androidx.media3:media3-ui:1.6.0")
    // Efeitos de vídeo (v1.9.0 — correção de cor): Brightness/Contrast/
    // HslAdjustment/RgbMatrix p/ setVideoEffects. Mesma versão 1.6.0.
    implementation("androidx.media3:media3-effect:1.6.0")
    // DataSource via OkHttp → ExoPlayer usa o MESMO DNS-over-HTTPS dos streams.
    implementation("androidx.media3:media3-datasource-okhttp:1.6.0")
    // MediaSession — controle pela tela bloqueada, fone Bluetooth e Google Assistant.
    implementation("androidx.media3:media3-session:1.6.0")
    // Cast (transmitir p/ Chromecast) — botão + sessão
    implementation("androidx.media3:media3-cast:1.6.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")
    implementation("com.google.android.gms:play-services-cast-framework:21.5.0")
    implementation("androidx.appcompat:appcompat:1.7.0") // tema p/ MediaRouteButton do Cast
    // Libmpv (Lote mpv 1, v1.36.0): AAR pré-compilado com libmpv.so +
    // libplayer.so p/ arm64-v8a E armeabi-v7a (APK universal, TV 32 bits).
    // SEM NDK no CI, SEM compilar código nativo. Maven Central, MIT.
    // v1.54.0 (Fix A1): volta p/ a 0.1.11 — a 0.1.12 morre de forma nativa dentro
    // do mpv.create() no aparelho do teste (6× no mesmo passo, "init: opções" →
    // morte sem "init: mpv.create() ok"), e a linha 0.2.x NÃO é opção: o .module
    // declara variantes Android, mas nenhum .aar é publicado no Maven Central, e ela exige stdlib
    // Kotlin 2.3 (o app usa 2.1.20). API da classe MPV é idêntica entre 0.1.11
    // e 0.1.12 (javap diff vazio) — troca de 1 linha, sem mudança de código.
    implementation("io.github.abdallahmehiz:mpv-android-lib:0.1.11")

    // VPN (Lote VPN, v1.40.0) — conexão de verdade (só gerenciamento até
    // a v1.39.0). Coordenadas conferidas no Maven Central em 2026-11-20
    // (POM 200 nas 4): o motor WireGuard traz o próprio VpnService
    // (GoBackend$VpnService, merge do manifesto do AAR) e o OpenVPN
    // traz o OpenVPNService (processo :openvpn, specialUse) + a notificação.
    // O openvpn 1.1.3 fixa basevpnprotocols/vpnprotocolsnotification 1.1.0
    // no POM — o pin 1.1.1 é a mais recente (latest) e é o que o
    // VpnServiceConnection/OpenVPNService do artefato inspecionado usa.
    implementation("com.wireguard.android:tunnel:1.0.20260102")
    implementation("io.github.tim06:openvpn:1.1.3")
    implementation("io.github.tim06:basevpnprotocols:1.1.1")
    implementation("io.github.tim06:vpnprotocolsnotification:1.1.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Fontes P2P dos addons (torrent). Nativo ARM pra celular e TV box, x86_64 só no debug (emulador).
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:2.1.0-39")
    debugImplementation("org.libtorrent4j:libtorrent4j-android-x86_64:2.1.0-39")
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    // Watch Party real (Lote 19, v1.29.0): WebRTC P2P (voz, vídeo, canal de
    // dados DTLS). `org.webrtc:google-webrtc` (1.0.32006) NÃO está mais no
    // Maven Central (o Google parou de publicar; o JCenter morreu) — o
    // sucessor mantido é `io.github.webrtc-sdk:android` (mesmo pacote
    // `org.webrtc.*`, BSD-3), conferido no Maven Central em 2026-11-17:
    // 150.7871.04 (M150, 24/out/2026). Custo: o AAR tem ~47 MB de nativo
    // (4 ABIs); só arm64-v8a + armeabi-v7a entram no APK (ver abiFilters),
    // mas o APK universal cresce na casa de +25–35 MB — é o preço do
    // WebRTC de verdade (sem ele, não há voz/vídeo P2P).
    implementation("io.github.webrtc-sdk:android:150.7871.04")

    testImplementation("junit:junit:4.13.2")
    // org.json de verdade nos testes de JVM (o do Android é só casca e lança "not mocked").
    testImplementation("org.json:json:20240303")
    // XmlPullParser de verdade para testar o guia XMLTV fora do Android.
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    // Nativo do Windows só pro teste do motor de torrent rodar no PC.
    testImplementation("org.libtorrent4j:libtorrent4j-windows:2.1.0-39")
    // SQLite de verdade no teste da migração do banco (roda no PC, sem emulador).
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")
}
