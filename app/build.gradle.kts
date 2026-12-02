plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// يُفعَّل Firebase فقط إذا وضعتَ ملف google-services.json الخاص بك داخل مجلد app/
val hasFirebase = file("google-services.json").exists()
if (hasFirebase) {
    apply(plugin = "com.google.gms.google-services")
}

// التوقيع بمفتاحك الخاص: يُفعَّل فقط إذا وُجدت متغيرات البيئة (يضبطها GitHub Actions من الأسرار).
// لا تضع ملف المفتاح ولا كلمات المرور في المستودع أبداً.
// رقم الاسم للعرض فقط (GITHUB_RUN_NUMBER). يعود إلى 1 في أي مستودع جديد، فلا نعتمد عليه في versionCode.
val runNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toIntOrNull() ?: 1

// versionCode يعتمد على وقت آخر commit (دقائق منذ 2026-01-01، يضبطه workflow في GT_BUILD_MINUTES).
// يزيد دائماً مهما كان المستودع أو عدّاد GitHub، فيُقبل البناء الجديد كتحديث فوق القديم بلا حذف.
val buildMinutes: Int = System.getenv("GT_BUILD_MINUTES")?.toIntOrNull()
    ?: ((System.currentTimeMillis() / 60_000L) - 29_453_760L).toInt().coerceAtLeast(1)

val keystorePath: String? = System.getenv("KEYSTORE_PATH")
val hasKeystore = !keystorePath.isNullOrBlank() && file(keystorePath).exists()

// اسم ملف الـ APK يحمل رقم الإصدار: GhostThief-v0.3.<رقم البناء>-...
base { archivesName.set("GhostThief-v0.3.$runNumber") }

android {
    namespace = "com.ghostthief.game"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ghostthief.game"
        minSdk = 24
        targetSdk = 36
        versionCode = buildMinutes * 10
        versionName = "0.3.$runNumber"
        buildConfigField("boolean", "FIREBASE_CONFIGURED", hasFirebase.toString())
    }

    buildFeatures { buildConfig = true }

    flavorDimensions += "ads"
    productFlavors {
        // بلا إعلانات ولا أي SDK إعلاني (تُبنى كـ release فقط عند الحاجة)
        create("noads") {
            dimension = "ads"
            versionCode = buildMinutes * 10
            buildConfigField("boolean", "ADS_ENABLED", "false")
        }
        // النسخة الأساسية: إعلانات Google AdMob (شبكة معتمدة لبرنامج Families) بمعاملة child-directed
        create("ads") {
            dimension = "ads"
            versionCode = buildMinutes * 10 + 1
            buildConfigField("boolean", "ADS_ENABLED", "true")
            // الافتراضي: معرّفات الاختبار الرسمية من Google. ضع معرّفاتك الحقيقية في gradle.properties عند النشر.
            fun prop(name: String, default: String) =
                (project.findProperty(name) as String?)?.trim()?.takeIf { it.isNotEmpty() } ?: default
            manifestPlaceholders["admobAppId"] = prop("ADMOB_APP_ID", "ca-app-pub-3940256099942544~3347511713")
            buildConfigField("String", "ADMOB_BANNER_ID", "\"" + prop("ADMOB_BANNER_ID", "ca-app-pub-3940256099942544/9214589741") + "\"")
            buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"" + prop("ADMOB_INTERSTITIAL_ID", "ca-app-pub-3940256099942544/1033173712") + "\"")
            buildConfigField("boolean", "ADMOB_REAL_IN_DEBUG", ((project.findProperty("ADMOB_REAL_IN_DEBUG") as String?)?.trim() == "true").toString())
            buildConfigField("String", "ADMOB_REWARDED_ID", "\"" + prop("ADMOB_REWARDED_ID", "ca-app-pub-3940256099942544/5224354917") + "\"")
        }
    }

    signingConfigs {
        // مفتاح تجريبي ثابت داخل المشروع: يجعل كل بناء بنفس التوقيع فيعمل التحديث فوق القديم بلا حذف.
        // للتجربة فقط — لا تنشر به على Google Play (استخدم مفتاحك عبر الأسرار).
        create("stable") {
            storeFile = file("ghostthief-debug.jks")
            storePassword = "ghostthief-debug"
            keyAlias = "ghostthief"
            keyPassword = "ghostthief-debug"
        }
        if (hasKeystore) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // دائماً المفتاح الثابت المضمّن: لا حاجة لأي أسرار، والتوقيع نفسه في كل مستودع وكل بناء
            // (نسخة release الموقّعة بمفتاحك الخاص لـ Google Play تبقى بالأسرار كما هي).
            signingConfig = signingConfigs.getByName("stable")
        }
        release {
            if (hasKeystore) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // مكتبة AdMob مبنية بإصدار Kotlin أحدث من مترجم المشروع (1.9.24) فيرفض قراءة ملفات metadata الخاصة بها
        // ("Module was compiled with an incompatible version of Kotlin"). نستخدم من AdMob واجهة جافا فقط،
        // فتخطّي فحص الإصدار آمن هنا.
        freeCompilerArgs += listOf("-Xskip-metadata-version-check")
    }

    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")

    // QR: توليد الرمز (مكتبة جافا صغيرة) + ماسح Google (بلا إذن كاميرا، يعمل على الجهاز)
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")

    implementation(platform("com.google.firebase:firebase-bom:33.1.2"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")

    // Google AdMob (معتمد في Families) — فقط في نكهة ads. الإصدار مثبّت حتى لا يتغير مع كل بناء.
    "adsImplementation"("com.google.android.gms:play-services-ads:25.5.0")

    testImplementation("junit:junit:4.13.2")
}

// نثبّت stdlib على إصدار المترجم (1.9.24) في مسارات الترجمة فقط، حتى لا يقرأ المترجم stdlib أحدث منه.
// أما وقت التشغيل (RuntimeClasspath) فنتركه يأخذ الأحدث الذي تحتاجه مكتبة AdMob، فلا يحدث NoSuchMethodError.
configurations.matching { it.name.endsWith("CompileClasspath") }.all {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" && requested.name.startsWith("kotlin-stdlib")) {
            useVersion("1.9.24")
        }
    }
}
