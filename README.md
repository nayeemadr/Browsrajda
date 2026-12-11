# Meta Auto Pro — Android Studio প্রজেক্ট (APK থেকে পুনর্গঠিত)

উৎস APK: `base__5_.apk` · Package: `com.aistudio.metaautopro.bjgtut` · Version 1.0 (code 1)
AI Studio-তে বানানো Kotlin + Jetpack Compose অ্যাপ, `minSdk 24`, `targetSdk/compileSdk 36`, AGP 9.1.1।

## এই ZIP-এ কী আছে

| পথ | অবস্থা |
|---|---|
| `build.gradle.kts`, `settings.gradle.kts`, `gradle/libs.versions.toml`, wrapper | APK-র ভেতরের `META-INF/*.version` থেকে পাওয়া **হুবহু লাইব্রেরি ভার্সন** |
| `app/src/main/AndroidManifest.xml` | আসল Manifest থেকে পুনর্গঠিত (লাইব্রেরি-injected অংশ বাদ) |
| `app/src/main/res/` | অ্যাপের নিজস্ব রিসোর্স (strings, colors, theme, ফন্ট ×3, আইকন, xml) |
| `app/src/main/assets/` | `ext/assets/selfie.jpg` |
| `app/src/main/java/com/example/MainActivity.kt` | **শুধু placeholder** — অ্যাপ লজিক এখানে নেই |
| `decompiled-reference/java/` | jadx দিয়ে ডিকম্পাইল করা ৮৯টি Java ফাইল — **শুধু পড়ার জন্য, build-এর অংশ নয়** |
| `docs/ANALYSIS.md` | আর্কিটেকচার ও কল-ফ্লো সারাংশ |

## কেন অ্যাপ লজিক সরাসরি কম্পাইল হয় না

APK থেকে মূল Kotlin সোর্স ফেরত পাওয়া যায় না। ডিকম্পাইলারের আউটপুট Java, এবং Compose/Kotlin-এর
mangled নাম (`Text--4IGK_g`, `Dp.constructor-impl`, `Result.isFailure-impl`, `box-impl` …)
৩৫টি ফাইলে মোট **২৮৬১ জায়গায়** আছে। এই নামগুলো Java সোর্সে লেখাই যায় না,
তাই `decompiled-reference/` বিল্ডে ঢোকালে শত শত error আসবে।

পুনর্গঠনের সময় যা ঠিক করা হয়েছে:
- jadx-এর বসানো `BuildConfig.VERSION_CODE/VERSION_NAME` কনস্ট্যান্ট আসল লিটারেলে (`1`, `"1.0"`) ফেরানো হয়েছে, যাতে `versionCode` বদলালে কোড না ভাঙে।
- `VaultLogsScreenKt$VaultLogsScreen$2$1.invokeSuspend` — jadx ব্যর্থ হয়েছিল; বাইটকোড ডাম্প দেখে হাতে লেখা (প্রতি ১ সেকেন্ডে `nowMs` আপডেট)।
- `lambda$-123` ধরনের অবৈধ নাম `lambda$_123` করা হয়েছে।
- `@Metadata`/`@DebugMetadata` অ্যানোটেশন ও R.java/BuildConfig.java বাদ (AGP নিজে বানায়)।

বাকি সমস্যা (পোর্টিং-এর সময় খেয়াল রাখুন):
- `ExtensionManager.maybeInterceptSubframeHtml(...)` — jadx "Code decompiled incorrectly" জানিয়েছে; try/catch ভেঙে গেছে। এই মেথড Kotlin-এ নতুন করে লিখতে হবে।
- ExtensionsScreenKt, VaultLogsScreenKt, WebGridScreenKt-এ বহু `Removed duplicated region` সতর্কতা — UI লজিক মিলিয়ে দেখা দরকার।

## পরামর্শিত পরবর্তী ধাপ

১. Android Studio (AGP 9.1.1 → Gradle 9.3.1, JDK 17) দিয়ে প্রজেক্ট খুলে Sync করুন।
২. AI Studio-তে মূল প্রজেক্ট থাকলে সেখান থেকেই Kotlin সোর্স এক্সপোর্ট করুন — সেটাই সবচেয়ে নির্ভুল।
৩. না থাকলে `decompiled-reference/` থেকে এক ফাইল করে Kotlin-এ পোর্ট করুন: `model/` → `storage/` → `engine/` → `ui/`।

## সতর্কতা

অ্যাপে License gate ও `RuntimeIntegrityGuard` আছে — এটি সাইনিং সার্টিফিকেট, package id (`BuildConfig.APPLICATION_ID`),
debuggable ফ্ল্যাগ ও hook যাচাই করে। এই প্রজেক্টে সেগুলো **অপরিবর্তিত**; নিজের সার্টিফিকেটে সাইন করা বিল্ড চালালে
অ্যাপ নিজেই লক হতে পারে। `applicationId` ঠিক `com.aistudio.metaautopro.bjgtut` রাখা হয়েছে।

এই sandbox থেকে Maven/Google repo-তে প্রবেশাধিকার ছিল না, তাই **Gradle sync/build চালিয়ে যাচাই করা হয়নি**।
