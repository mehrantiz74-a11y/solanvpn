# صولان وی‌پی‌ان

صولان وی‌پی‌ان دو بخش دارد:

- برنامه اندروید برای وصل شدن به سرور
- پنل مدیریت فارسی روی سرور، ساخته‌شده با FastAPI

این پروژه را خودتان روی سرور اوبونتو نصب می‌کنید. رمزها داخل مخزن نیستند.

## نصب سریع روی سرور اوبونتو

روی اوبونتو ۲۲.۰۴، ۲۴.۰۴ یا ۲۶.۰۴ این دستورها را اجرا کنید:

```bash
git clone https://github.com/mehrantiz74-a11y/solanvpn.git solanvpn
cd solanvpn
sudo bash install.sh
```

نصب‌کننده نام کاربری مدیر را می‌پرسد. پیش‌فرض `Mehran` است. اگر رمز را خالی بگذارید، یک رمز قوی ساخته می‌شود و فقط یک بار در پایان نشان داده می‌شود.

نسخهٔ فعلی برنامه اندروید `2.0.12` با `versionCode` برابر `14` است. برنامه به `https://solan.mehransrv.ir` وصل می‌شود و ترافیک HTTP ساده را قبول نمی‌کند.

بعد از نصب، پنل اینجاست:

`https://solan.mehransrv.ir/admin`

فایل برنامه را در این مسیر بگذارید تا از سرور دانلود شود:

`/var/www/solanvpn-dl/SolanVPN-universal.apk`

آدرس دانلود:

`https://solan.mehransrv.ir/download/SolanVPN-universal.apk`

برای نصب بدون پرسش می‌توانید این متغیرها را بگذارید: `SOLAN_ADMIN_USER`، `SOLAN_ADMIN_PASS`، `SOLAN_PORT`، `SOLAN_REPO_URL`، `SOLAN_DIR`.

## آپدیت پنل بدون پاک شدن اطلاعات

دوباره همان نصب را اجرا کنید:

```bash
cd solanvpn
git pull
sudo bash install.sh
```

اجرای دوباره، فایل `/opt/solanvpn/backend/.env` و پایگاه داده `data/solanvpn.db` را نگه می‌دارد. کاربرها و تنظیمات پاک نمی‌شوند.

## ساخت فایل نصبی اندروید

روی کامپیوتری که Android SDK و JDK دارد:

```bash
cd android
./gradlew :app:assembleUniversalRelease
```

خروجی:

`android/app/build/outputs/apk/universal/release/app-universal-release.apk`

برای آپدیت روی گوشی، همیشه همان کلید امضای قبلی را نگه دارید. اگر کلید عوض شود، اندروید آپدیت را نصب نمی‌کند.

## فایربیس و کلید امضا — Firebase and signing

- برای فعال شدن اعلان‌های فایربیس، فایل `google-services.json` را قبل از ساخت برنامه در `android/app/google-services.json` قرار دهید. Place `google-services.json` in `android/app/` before building the Android app.
- روی سرور، متغیر `FCM_SERVICE_ACCOUNT_FILE` را در `/opt/solanvpn/backend/.env` روی مسیر فایل حساب سرویس Firebase Admin SDK قرار دهید و سرویس `solanvpn` را دوباره راه‌اندازی کنید. فایل را خارج از پوشهٔ کد و در مسیری قابل خواندن برای سرویس نگه دارید. On the server, set `FCM_SERVICE_ACCOUNT_FILE` to the path of the Firebase Admin SDK service-account JSON file.
- کلید امضای برنامه در این صفحهٔ گیت‌هاب قرار ندارد. فایل `.jks` و `android/keystore.properties` باید جداگانه و امن نگهداری شوند و قبل از ساخت نسخهٔ منتشرشده از محل امن برگردانده شوند. The signing key is not stored in this repository.
- هیچ‌کدام از فایل‌های تنظیمات فایربیس یا کلید امضا را منتشر نکنید؛ این فایل‌ها در `.gitignore` قرار دارند.
- کاربران نسخهٔ ۲.۰.۹ به دلیل تغییر کلید امضا باید یک بار برنامهٔ قبلی را پاک کنند و نسخهٔ ۲.۰.۱۰ را نصب کنند. نسخه‌های بعدی با همین کلید جدید آپدیت می‌شوند.

## دستورات مفید سرور

```bash
systemctl status solanvpn
journalctl -u solanvpn -e
systemctl restart solanvpn
```

پشتیبان یک‌کلیکی از پنل مدیریت، بخش «بکاپ و بازگردانی»، فایل زیپ کاربران، سهمیه‌ها، سرورها و نشست ورود را می‌سازد و همان فایل را دوباره بازمی‌گرداند. قبل از بازگردانی، یک نسخهٔ `.bak` از پایگاه فعلی روی سرور می‌ماند.

پشتیبان دستی:

```bash
sudo cp /opt/solanvpn/backend/data/solanvpn.db ~/solanvpn-backup.db
sudo cp /opt/solanvpn/backend/.env ~/solanvpn-backup.env
```

## امنیت

این فایل‌ها را هرگز در گیت‌هاب یا جای عمومی نگذارید:

- `/opt/solanvpn/backend/.env`
- `solanvpn.db`
- فایل کلید امضا با پسوند `.jks`
- `android/keystore.properties`
- `android/app/google-services.json`
- فایل Firebase Admin SDK

رمز مدیر و کلید نشست فقط روی خود سرور ساخته می‌شوند.
