# Подключение Android push (TrenDay 0.0.28)

Код клиента и очереди FCM HTTP v1 добавлен. Отсутствие конфигурации — нормальное состояние: APK работает, настройка показывает «Firebase ещё не настроен на сервере». Для реальной доставки нужен проект владельца, Google Play services на устройстве, сеть и разрешение Android. Установленный APK не обязан публиковаться в Google Play.

## Действия владельца проекта
1. Открыть https://console.firebase.google.com/ под собственным Google-аккаунтом, создать проект TrenDay. Analytics не обязателен.
2. В настройках проекта добавить Android-приложение с точным package `ru.trenday.app` (не ru.trenday.app.preview). Скачать `google-services.json`. Для Messaging обычно SHA сертификата не требуется.
3. Проверить, что Firebase Cloud Messaging API (HTTP v1) включён. Создать выделенную service account с правами отправки FCM (Firebase Cloud Messaging API Admin, roles/firebasecloudmessaging.admin); создать JSON-ключ для этой service account, если доступно по политике организации. Не использовать ключ Owner/Editor, не включать лишние сервисы.
4. Передать оба файла непосредственно на VPS по существующему защищённому административному каналу. Не прикладывать service-account.json в чат, GitHub Issues, публичный репозиторий или release APK.

## VPS
Использовать HOME именно процесса trenday.service (того же пользователя, у которого ~/.trenday-push/vapid.pem). Не предполагать, что HOME SSH пользователя совпадает. Проверить конфигурацию systemd и владельца процесса без вывода секретов. Установить файлы:
- `$HOME/.trenday-fcm/google-services.json` — public Android configuration;
- `$HOME/.trenday-fcm/service-account.json` — private service account, режим 0600, владелец пользователя службы;
- каталог 0700, доступ только пользователю службы.
Файлы должны быть вне /opt/trenday/current, ветки deployment и релизных каталогов. Не добавлять файлы в Git. Сервер читает только поля public client config для API и использует private key внутри процесса. Путь/mtime кешируются; новую конфигурацию можно подхватить без смены APK. Не менять существующие ключи VAPID/подписи.

## Приёмка
- После успешного CI 0.0.28, на Android войти в синтетический аккаунт, разрешить системные уведомления, настройки → Уведомления → Серверные push → Проверить сервер push / Включить push.
- «Устройство зарегистрировано» означает регистрацию, не факт доставки. Нажать серверный тест, закрыть приложение обычным способом (не Force Stop), проверить через 15 секунд и далее реальные события чата/расписания.
- Проверить другой аккаунт, отключение категории, read cursor, исключение участника, logout, повторный вход, ротацию токена, обычную выгрузку процесса и Doze. Устройства без Google Play services требуют отдельного транспорта. Native session сейчас истекает через 24 часа, по истечении доставка останавливается.
- Серверный лог содержит только HTTP status, без регистрации, токенов, секретов и тела сообщения. При невозможности отправки проверять доступ VPS к oauth2.googleapis.com и fcm.googleapis.com. Не обходить разрешения или ограничение сети.
- Документация: https://firebase.google.com/docs/android/setup ; https://firebase.google.com/docs/cloud-messaging/send/v1-api ; https://firebase.google.com/docs/cloud-messaging/android/receive-messages .
