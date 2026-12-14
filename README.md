# ILCE WiFi Webcam

**Sony α5000 как беспроводная веб-камера для Windows 11.** Камера передаёт изображение по домашней сети, приложение Windows показывает превью и по кнопке добавляет виртуальную камеру **Sony WiFi Webcam**. Для работы не нужны HDMI-захват, OBS, Sony Imaging Edge или телефон. Звук берётся с микрофона ПК.

> **Статус: beta, `v0.9.0-beta.1`.** Проверены настоящее превью с α5000 на ПК и отдельно вывод виртуальной камеры в системный видеоклиент. Полный путь через Teams, Zoom или Meet пока не подтверждён. Кадр **1024×768 (4:3)**, не 1280×720.

*[English summary](#english-summary) · [Скачать beta](https://github.com/mentalprotector/ilce-wifi-webcam/releases/tag/v0.9.0-beta.1) · [История изменений](CHANGELOG.md)*

## Что понадобится

| | Требование |
|---|---|
| Камера | **Sony α5000 (ILCE-5000)** со штатной [прошивкой Sony 1.10](https://www.sony.com/electronics/support/downloads/W0010069). Проверено на этой модели и версии; поддержку других камер и прошивок пока не заявляем. |
| ПК | **Windows 11 x64 (Intel/AMD), 22H2 или новее**. Для запуска нужен [Microsoft .NET Desktop Runtime 10.0, Windows x64](https://dotnet.microsoft.com/en-us/download/dotnet/10.0). Runtime в ZIP не входит. Windows 10 и ARM64 не поддерживаются этим выпуском. |
| Сеть | Камера и ПК в одной доверенной локальной сети. [Wi‑Fi камеры работает на 2,4 ГГц](https://www.sony.com/electronics/support/e-mount-body-ilce-5000-series/ilce-5000l/specifications); ПК можно подключить к тому же роутеру по Ethernet или Wi‑Fi, если сегменты видят друг друга. |
| Для установки | Заряженный аккумулятор, USB-кабель с передачей данных, [Sony-PMCA-RE для Windows](https://github.com/ma1co/Sony-PMCA-RE/releases/latest). Права администратора нужны на ПК один раз, чтобы зарегистрировать компонент виртуальной камеры. |

## Установка и первый запуск

### 1. Скачать два файла

Со [страницы релиза](https://github.com/mentalprotector/ilce-wifi-webcam/releases/tag/v0.9.0-beta.1) скачайте:

- `ILCE-WiFi-Pair-v0.9.apk` для камеры.
- `SonyWiFiWebcam-Windows-v0.9.0-beta.1-x64.zip` для ПК.
- `SHA256SUMS.txt` для проверки файлов. В PowerShell выполните `Get-FileHash .\ILCE-WiFi-Pair-v0.9.apk -Algorithm SHA256` и `Get-FileHash .\SonyWiFiWebcam-Windows-v0.9.0-beta.1-x64.zip -Algorithm SHA256` из папки загрузки; сравните каждый хеш с соответствующей строкой. Подробнее: [Get-FileHash](https://learn.microsoft.com/en-us/powershell/module/microsoft.powershell.utility/get-filehash).

### 2. Поставить приложение на Sony

1. Зарядите аккумулятор, включите камеру и подключите её к ПК по USB. В меню **Setup → USB Connection** оставьте **Auto** или выберите **Mass Storage**, если инструмент не видит камеру. См. [инструкцию Sony по USB](https://helpguide.sony.net/gbmig/44879441/v1/en/contents/TP0000226675.html).
2. Запустите `pmca-gui.exe` из [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE/releases/latest). При необходимости на вкладке **Camera info** нажмите **Get camera info**.
3. Откройте **Install app → Open apk...**, выберите `ILCE-WiFi-Pair-v0.9.apk` и нажмите **Install selected app**. Дождитесь сообщения об успешной установке, затем отсоедините USB. Это установка PMCA-приложения, не замена прошивки. Для неё не нужны **Update firmware**, **Tweaks**, сервисный режим или Zadig. См. [PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE#app-installer).
4. На камере откройте **MENU → Application → Application List → ILCE WiFi Pair** ([справка Sony](https://helpguide.sony.net/gbmig/44879441/v1/en/contents/TP0000301911.html)). Если уже стоит прототип **ILCE WiFi Webcam 0.8**, его можно оставить, но перед запуском beta выйдите из старого приложения. Оба используют один видеотракт и порт `8080`.

Магазин PlayMemories Camera Apps [закрыт Sony](https://www.sony.com/electronics/support/articles/00289030), аккаунт магазина для этой установки не нужен. Проект не связан с Sony; используйте APK из релиза, а не случайные прошивки из сети.

### 3. Сохранить домашнюю сеть на камере

На Sony выберите **MENU → Wireless → Access Point Set.**, выберите сеть 2,4 ГГц и введите пароль. Отключите режим полёта, если он включён. [Официальная инструкция](https://helpguide.sony.net/gbmig/44879441/v1/en/contents/TP0000226702.html).

**Необязательно, но удобно:** если Sony не держит соединение с сохранённой точкой, установите [OpenMemories: Tweak](https://github.com/ma1co/OpenMemories-Tweak/releases/latest) через PMCA-RE. Затем откройте **OpenMemories: Tweak → Developer → Enable Wifi**. Эта опция помогает держать соединение с сохранённой точкой. Для веб-камеры не включайте **Enable Telnet**, **Enable ADB** и не меняйте другие параметры Tweak. См. [описание настройки](https://github.com/ma1co/OpenMemories-Tweak#developer). Если приложение **ILCE WiFi Pair** уже показывает IP, Tweak не обязателен.

### 4. Установить Windows-компонент и связать устройства

1. Установите [.NET Desktop Runtime 10.0 x64](https://dotnet.microsoft.com/en-us/download/dotnet/10.0). Нужен **Desktop Runtime**, не только обычный .NET Runtime.
2. Полностью распакуйте Windows ZIP. Запустите `Install camera.cmd` и подтвердите UAC. Скрипт один раз устанавливает и регистрирует компонент Media Foundation из комплекта. Если хотите проверить только превью, можете пока не запускать установщик.
3. Обычным двойным щелчком откройте `App/SonyWifiWebcam.App.exe`. Ежедневный запуск от администратора не нужен.
4. На камере запустите **ILCE WiFi Pair** и дождитесь **IP**. Коротко нажмите **центр колеса**, чтобы показать шестизначный код. В Windows введите **только IP** и **Код**, нажмите **Подключить**. Должно появиться живое превью с разрешением и счётчиком к/с.
5. Нажмите **Включить веб-камеру**. В настройках видео нужного приложения выберите **Sony WiFi Webcam**. Windows может добавить к имени **(Windows Virtual Camera)**, это [поведение Media Foundation](https://learn.microsoft.com/en-us/windows/win32/api/mfvirtualcamera/nf-mfvirtualcamera-mfcreatevirtualcamera). Оставьте оба приложения открытыми и выберите микрофон отдельно.

PIN действителен **90 секунд** и используется один раз. После пяти неверных попыток коротко нажмите центр колеса ещё раз. Windows запоминает доступ для введённого IP; при следующем запуске можно нажать **Подключить** без кода. Если IP сменился, введите новый адрес и код. **Забыть** удаляет только сохранённую привязку на этом ПК. Чтобы отозвать доступ всех ПК, удерживайте **центр колеса** на камере около двух секунд и отпустите: старый доступ перестанет работать, появится новый PIN.

## Что реально проверили

| Проверка | Результат |
|---|---|
| Камера → Windows-превью | На физической α5000 с Sony 1.10 установили APK 0.9 и связали устройства через PIN. Windows декодировала **80 кадров 1024×768, около 17 к/с** в коротком замере. Это показатель конкретной сети и сцены, не обещанная частота. |
| Windows → системный видеоклиент | На тестовом ПК зарегистрировали компонент. В отдельном тесте нативный **DirectShow**-клиент получил **60 кадров, 8 сменяющихся тестовых рисунков за 3 секунды** от виртуальной камеры. В этом тесте источник кадров синтетический. |
| Камера → Windows → приложение для звонков | Отдельный сквозной тест с реальной камерой в Teams, Zoom или Meet ещё нужен. Длительные сеансы и другие модели не проверены. |

Ранее в прямом замере камерного потока было около **20 к/с**. Поток ограничен сетью 2,4 ГГц, сценой и настройками камеры; 30 к/с, 16:9, 720p и 1080p в этой beta не обещаем. На Sony один активный видеоклиент: закройте сторонний просмотр, прежде чем соединяться из Windows.

## Если что-то не работает

| Симптом | Что проверить |
|---|---|
| PMCA-RE не видит Sony | Кабель должен передавать данные. Переподключите USB напрямую, попробуйте **Mass Storage**. Закройте другие программы, которые держат камеру по USB. Обновление прошивки или замена USB-драйвера для установки этого APK не требуются. |
| Установка APK остановилась с `505` | В нашем прогоне причиной оказался разряженный аккумулятор; зарядка позволила продолжить. Если повторилось с заряженной камерой, сохраните точное сообщение PMCA-RE и не запускайте вместо установки обновление прошивки. |
| На Sony нет IP, Windows не видит IP | Сохраните правильную сеть 2,4 ГГц, проверьте режим полёта и перезапустите **ILCE WiFi Pair**. У роутера гостевые сети и изоляция клиентов могут блокировать связь. Введите только показанный IP, без `http://` и `:8080`. Для диагностики TCP: `Test-NetConnection 192.168.1.24 -Port 8080`, заменив пример на адрес с экрана Sony. |
| Код не принят | Нажмите центр колеса на Sony для свежего PIN и введите все шесть цифр, включая начальные нули. Откройте именно **ILCE WiFi Pair**, а не прототип 0.8. |
| Есть превью, но веб-камеры нет | Проверьте успешный запуск `Install camera.cmd`, .NET Desktop Runtime 10 x64 и кнопку **Включить веб-камеру**. Затем перезапустите видеоклиент. Проверьте [доступ к камере в настройках Windows](https://support.microsoft.com/en-us/windows/privacy/manage-app-permissions-for-a-camera-in-windows) и разрешение сайта в браузере. На Windows 11 N может понадобиться [Media Feature Pack](https://support.microsoft.com/en-us/windows/experience/platform-variants/media-feature-pack-for-windows-10-11-n-february-2023); эта редакция отдельно не проверялась. |
| Превью дёргается или перестало обновляться | Проверьте заряд, сигнал 2,4 ГГц и что нет другого видеоклиента. Поднесите камеру ближе к роутеру. Нажмите **Отключить**, затем **Подключить**. При Wi‑Fi соединении без кадров проверьте, что Sony открыта в приложении и показывает нормальное превью. |

Для отчёта об ошибке полезны модель и прошивка Sony, сборка Windows (`winver`), версия Desktop Runtime, этап отказа и точное сообщение. **Не публикуйте PIN, путь доступа, пароль Wi‑Fi или личные данные из логов.** Чтобы удалить только APK с камеры, воспользуйтесь [Application Management → Manage and Remove](https://helpguide.sony.net/gbmig/44879441/v1/en/contents/TP0000226712.html) и выберите **ILCE WiFi Pair**. Выключение виртуальной камеры в окне приложения завершает её текущую сессию; зарегистрированный Windows-компонент при этом остаётся.

## Как это работает

Sony отдаёт кадры аппаратного JPEG-превью. APK передаёт их по **HTTP MJPEG** внутри локальной сети, Windows декодирует, показывает превью, а при включённом выводе передаёт кадры NV12 виртуальной камере Media Foundation. Реальный JPEG от Sony иногда приходит с выравнивающими байтами после конца изображения; Windows-клиент убирает этот хвост перед декодированием.

Первичное сопряжение: `POST /pair` на **TCP 8080** с локальным PIN; успешный ответ выдаёт отдельный длинный ключ доступа к потоку. Windows хранит привязку через DPAPI текущего пользователя. Трафик **не зашифрован**: пользуйтесь только доверенной локальной сетью и не пробрасывайте `8080` в интернет. Сопряжение закрыто по умолчанию и открывается физической кнопкой.

## Источники и сборка

- Для APK — Android API 10, ECJ, D8 и Android Build Tools. См. [сборку APK](camera/BUILD.md); для Windows-компонента — .NET 10 SDK x64. Sony firmware, Sony-PMCA-RE, OpenMemories: Tweak, средства сборки и приватные ключи подписи в релиз не входят.
- [OpenMemories Framework](https://github.com/ma1co/OpenMemories-Framework), [GhostBuffer](https://github.com/CaskLabs/GhostBuffer) и [ILCE Remote](https://github.com/Oein/sony-remote-reboot) были ориентирами для работы с Sony preview API.
- Часть реализации Media Foundation и обмена кадрами на ПК адаптирована из [vCamService v1.0.0, Josh Luedeman](https://github.com/JoshLuedeman/vCamService/releases/tag/v1.0.0), commit `8510fef`. [README тега](https://github.com/JoshLuedeman/vCamService/blob/v1.0.0/README.md) указывает MIT. Приложение не требует установленного vCamService.
- Используется [DirectNCore 1.18.0, Simon Mourier](https://www.nuget.org/packages/DirectNCore/1.18.0), [MIT](https://github.com/smourier/DirectN/blob/master/LICENSE). Лицензии сторонних компонентов относятся к соответствующим компонентам, а не ко всему проекту. См. [уведомления о сторонних компонентах](THIRD_PARTY_NOTICES.md).

## English summary

**Beta for Sony α5000 (ILCE-5000, Sony firmware 1.10) and Windows 11 x64 22H2+.** Install the camera APK over USB with Sony-PMCA-RE and install Microsoft .NET Desktop Runtime 10 x64. Extract the Windows ZIP, run `Install camera.cmd` once with UAC approval, then launch `App/SonyWifiWebcam.App.exe` normally. Open **ILCE WiFi Pair** on the camera and press the center button. Enter its IP and six-digit PIN on Windows, connect, then enable **Sony WiFi Webcam**. The Russian UI buttons are **Подключить** (Connect) and **Включить веб-камеру** (Enable webcam). Use a separate microphone and a trusted LAN. Real camera preview and a separate synthetic Windows virtual-camera test passed; meeting apps have not yet been verified.
