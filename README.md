<div dir="rtl">

# نزّلها (Nazzilha)

تطبيق أندرويد مستقل لتحميل الفيديو والموسيقى والصور من الروابط. الصق الرابط، اختر الجودة، ويُحفظ الملف في هاتفك.

## ماذا يفعل

- يعرض كل الدقات المتاحة للفيديو (360 / 480 / 720 / 1080 / 4K …) مع الحجم التقريبي.
- ثلاثة أوضاع: فيديو وصوت، فيديو بلا صوت، موسيقى فقط (MP3 بجودة 320 / 192 / 128 أو M4A الأصلي).
- يحمّل الصور: رابط صورة مباشر، أو منشور فيه عدة صور، أو صور صفحة عادية.
- يستقبل الروابط من زر «مشاركة» في أي تطبيق آخر.
- يكمل التحميل بعد الخروج من التطبيق، ويستأنفه من حيث توقف إذا انقطع الإنترنت أو أغلقه النظام.
- يعرض التقدّم والسرعة والوقت المتبقي في الإشعار أعلى الشاشة، ويحفظ السجل.
- إذا لم يعرف المحرك الموقع، يفتح التطبيق الصفحة ويلتقط الفيديو منها.
- يحدّث محرك التحميل بنفسه يومياً، ويتحقق من سلامة الملف قبل استخدامه.
- واجهة عربية وإنجليزية، ووضع فاتح وداكن. يعمل على أندرويد 7 فما فوق.

## حدوده

- لا يحمّل المحتوى المحمي بـ DRM (مثل Netflix وSpotify) ولا البث المباشر قبل انتهائه.
- بعض المواقع (مثل إنستغرام) تطلب تسجيل الدخول؛ يظهر عندها زر لذلك داخل التطبيق.
- المواقع تتغيّر باستمرار، وقد يتوقف أحدها مؤقتاً إلى أن يصدر تحديث للمحرك.

</div>

## Build

Needs JDK 17+ and the Android SDK (platform 36).

```sh
./gradlew :app:testDebugUnitTest   # tests
./gradlew :app:assembleRelease     # one APK per CPU type in app/build/outputs/apk/release
scripts/update_engine.sh           # refresh the bundled yt-dlp and gallery-dl
```

To sign with your own key, create `keystore.properties` (git-ignored) with `storeFile`, `storePassword`,
`keyAlias` and `keyPassword`. Without it the release build uses the local debug key.

## Third-party software

[yt-dlp](https://github.com/yt-dlp/yt-dlp) (Unlicense), [gallery-dl](https://github.com/mikf/gallery-dl) (GPL-2.0),
[youtubedl-android](https://github.com/JunkFood02/youtubedl-android) (GPL-3.0), [FFmpeg](https://ffmpeg.org) (LGPL/GPL),
IBM Plex Sans Arabic (OFL-1.1), Material Symbols (Apache-2.0).
Because of the GPL components, distributing the app means also offering its source code under the GPL.
