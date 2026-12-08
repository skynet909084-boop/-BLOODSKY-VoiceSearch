# Постоянная подпись BLOODSKY VoiceSearch

Ключ создаётся **один раз** на компьютере владельца, хранится вне репозитория и резервируется на независимом носителе. Не отправляйте ключ или пароль в чат и не публикуйте их.

## 1. Windows: создать ключ (JDK 17+)

Откройте PowerShell. Команды ниже предполагают, что `keytool.exe` доступен в PATH.

```powershell
$dir = Join-Path $env:USERPROFILE "BLOODSKY-signing"
New-Item -ItemType Directory -Force $dir | Out-Null
$ks = Join-Path $dir "voicesearch-release.p12"
$cert = Join-Path $dir "voicesearch-cert.der"
if (Test-Path $ks) { throw "Ключ уже существует. Не создавайте другой." }
keytool -genkeypair -storetype PKCS12 -keystore $ks -alias bloodsky-voicesearch -keyalg RSA -keysize 3072 -validity 36500 -dname "CN=BLOODSKY VoiceSearch"
if ($LASTEXITCODE -ne 0) { throw "Ошибка создания ключа" }
keytool -exportcert -storetype PKCS12 -keystore $ks -alias bloodsky-voicesearch -file $cert
if ($LASTEXITCODE -ne 0) { throw "Ошибка экспорта сертификата" }
(Get-FileHash -Algorithm SHA256 $cert).Hash
```

Запомните пароль PKCS12. Он же используется для ключа. Сохраните файл p12 и пароль отдельно в защищённом месте; потеря ключа не позволит обновлять установленный релиз.

## 2. Секреты GitHub

Settings → Secrets and variables → Actions → New repository secret.

- ANDROID_KEYSTORE_BASE64 — содержимое PKCS12 в Base64, не сам путь. В PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes($ks)) | Set-Clipboard`. Вставьте в поле секрета и очистите буфер: `Set-Clipboard -Value ""`.
- ANDROID_KEYSTORE_PASSWORD — пароль PKCS12.
- ANDROID_CERT_SHA256 — результат Get-FileHash сертификата DER из шага 1. Это публичный отпечаток, который защищает от случайной смены ключа; его нельзя менять при обычных обновлениях.

При наличии GitHub CLI можно вместо копирования выполнить `[Convert]::ToBase64String([IO.File]::ReadAllBytes($ks)) | gh secret set ANDROID_KEYSTORE_BASE64 --repo skynet909084-boop/-BLOODSKY-VoiceSearch`, затем `gh secret set ANDROID_KEYSTORE_PASSWORD --repo skynet909084-boop/-BLOODSKY-VoiceSearch` и ввести пароль в интерактивном запросе, затем `(Get-FileHash -Algorithm SHA256 $cert).Hash | gh secret set ANDROID_CERT_SHA256 --repo skynet909084-boop/-BLOODSKY-VoiceSearch`.

## 3. Сборка

Actions → Build Android APK → Run workflow → main. При отсутствии всех секретов доступен только debug; если настроена лишь часть, подпись завершится ошибкой. При верном ключе появится артефакт без суффикса -debug, содержащий подписанный APK и SHA256SUMS.txt. GitHub проверяет подпись и отпечаток сертификата.

## 4. Однократная миграция

1. Создать ZIP в рабочем приложении 1.1.0 и сохранить вне приложения. Убедиться, что он доступен и не пуст.
2. Скачать и распаковать подписанный APK; проверить, что артефакт не debug.
3. Только затем удалить старое debug-приложение, установить подписанное приложение, восстановить ZIP.
4. Проверить документы, историю, голосовой поиск и встроенную базу.
5. Все последующие релизы с неизменным ключом и увеличенным versionCode устанавливаются поверх текущего.

Не удаляйте старый APK до готовности подписанного релиза и резервной копии. Не используйте debug для обновления release.
