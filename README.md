# تبدیل (Tabdil)

تبدیل فایل ویدیویی/صوتی/متنی به متن، و ضبط صدا در پس‌زمینه با تبدیل هم‌زمان به متن — کاملاً آفلاین روی اندروید با [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Whisper int8 + Silero VAD).

**دانلود APK:** بخش [Releases](../../releases) همین مخزن.

## چرا مدل‌ها در مخزن نیستند

GitHub فایل بزرگ‌تر از ۱۰۰ مگابایت را قبول نمی‌کند، بنابراین این‌ها در مخزن نیستند و APK در Releases قرار دارد:

- `app/src/main/assets/models/` → `base-encoder.int8.onnx`، `base-decoder.int8.onnx`، `base-tokens.txt`، `silero_vad.onnx`
- `_tools/sherpa-onnx.aar` (نسخهٔ آمادهٔ اندروید sherpa-onnx)

## بیلد

```bash
./gradlew :app:assembleDebug
```

پیش‌نیاز: JDK 17، Android SDK (compileSdk 35، buildTools 35.0.0)، و فایل‌های بالا در مسیرهایشان.

> `build.gradle` از آینهٔ Aliyun برای Google Maven استفاده می‌کند چون `dl.google.com` در محیط بیلد دسترسی نداشت؛ در صورت نیاز می‌توانید آن خطوط را حذف کنید.
