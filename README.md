# تبدیل (Tabdil)

تبدیل فایل ویدیویی/صوتی/متنی به متن، و ضبط صدا در پس‌زمینه با تبدیل هم‌زمان به متن — کاملاً آفلاین روی اندروید با [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Whisper int8 + Silero VAD).

**دانلود APK:** بخش [Releases](../../releases) همین مخزن.

## مدل‌ها

مدل‌ها داخل APK نیستند تا حجم برنامه کم بماند. در اولین اجرا، خود برنامه حدود ۱۵۴ مگابایت مدل را از [release مدل‌ها](../../releases/tag/models-v1) دانلود و در پوشهٔ خصوصی برنامه (`files/models`) ذخیره می‌کند و از آن به بعد همه‌چیز آفلاین است.

- `base-encoder.int8.onnx`، `base-decoder.int8.onnx`، `base-tokens.txt` (Whisper base چندزبانه)
- `silero_vad.onnx` (تشخیص گفتار برای تکه‌تکه کردن صدا)

## بیلد

```bash
./gradlew :app:assembleDebug
```

پیش‌نیاز: JDK 17، Android SDK (compileSdk 35، buildTools 35.0.0) و فایل `_tools/sherpa-onnx.aar` کنار پروژه (این فایل چون بزرگ‌تر از سقف GitHub است در مخزن نیست؛ از [انتشارهای sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx/releases) قابل دریافت است).

> `build.gradle` از آینهٔ Aliyun برای Google Maven استفاده می‌کند چون `dl.google.com` در محیط بیلد دسترسی نداشت؛ در صورت نیاز می‌توانید آن خطوط را حذف کنید.
