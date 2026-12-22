# صولان وی‌پی‌ان

سولان وی‌پی‌ان دو بخش دارد:

- برنامه اندروید برای وصل شدن به سرور
- پنل مدیریت فارسی روی سرور، ساخته‌شده با FastAPI

این پروژه را خودتان روی سرور اوبونتو نصب می‌کنید. رمزها داخل مخزن نیستند.

## نصب سریع روی سرور اوبونتو

روی اوبونتو ۲۲.۰۴، ۲۴.۰۴ یا ۲۶.۰۴ این دستورها را اجرا کنید:

```bash
git clone https://origin.cursor.com/mehran-tizhoosh/tmp-78be9ab90d0b144c.git solanvpn
cd solanvpn
sudo bash install.sh
```

نصب‌کننده نام کاربری مدیر را می‌پرسد. پیش‌فرض `Mehran` است. اگر رمز را خالی بگذارید، یک رمز قوی ساخته می‌شود و فقط یک بار در پایان نشان داده می‌شود.

نسخهٔ فعلی برنامه اندروید `2.0.5` با `versionCode` برابر `7` است. برنامه به `https://solan.mehransrv.ir` وصل می‌شود و ترافیک HTTP ساده را قبول نمی‌کند.

بعد از نصب، پنل اینجاست:

`https://solan.mehransrv.ir/admin`

فایل برنامه را در این مسیر بگذارید تا از سرور دانلود شود:

`/var/www/solanvpn-dl/SolanVPN-arm64.apk`

آدرس دانلود:

`https://solan.mehransrv.ir/download/SolanVPN-arm64.apk`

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
./gradlew :app:assembleArm64Release
```

خروجی:

`android/app/build/outputs/apk/arm64/release/app-arm64-release.apk`

برای آپدیت روی گوشی، همیشه همان کلید امضای قبلی را نگه دارید. اگر کلید عوض شود، اندروید آپدیت را نصب نمی‌کند.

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

این فایل‌ها را هرگز داخل گیت یا مخزن عمومی نگذارید:

- `/opt/solanvpn/backend/.env`
- `solanvpn.db`
- فایل کلید امضا با پسوند `.jks`
- `android/keystore.properties`

رمز مدیر و کلید نشست فقط روی خود سرور ساخته می‌شوند.
