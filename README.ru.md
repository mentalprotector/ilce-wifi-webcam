# Sony α5000 как веб-камера по Wi-Fi

[English](README.md) · **Русский**

Подключай свою Sony α5000 (ILCE-5000) как веб-камеру к ПК через Wi-Fi.

**Текущий результат: 1024 × 768, в среднем 17 кадров/с.**

## Что понадобится

- [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE) ([скачать](https://github.com/ma1co/Sony-PMCA-RE/releases/latest)): устанавливает APK на камеру по USB.
- [OpenMemories: Tweak](https://github.com/ma1co/OpenMemories-Tweak) ([скачать](https://github.com/ma1co/OpenMemories-Tweak/releases/latest)): рекомендуется, чтобы камера оставалась подключённой к Wi-Fi.
- [Файлы беты](https://github.com/mentalprotector/ilce-wifi-webcam/releases/tag/v0.9.0-beta.1): `ILCE-WiFi-Pair-v0.9.apk` для Sony и ZIP для Windows.
- Windows 11 x64 (22H2 или новее) и [.NET Desktop Runtime 10 x64](https://dotnet.microsoft.com/en-us/download/dotnet/10.0#runtime-desktop-10.0).
- Заряженный аккумулятор, USB-кабель с передачей данных и доверенная локальная сеть. Камера подключается к Wi-Fi 2,4 ГГц, ПК может быть подключён к тому же роутеру по кабелю или Wi-Fi.

## Как подключить

1. **Установи APK.** Подключи Sony по USB. В Sony-PMCA-RE открой **Install app**, выбери `ILCE-WiFi-Pair-v0.9.apk` и нажми **Install selected app**. Если камера не определяется, попробуй **Setup → USB Connection → Mass Storage**. При ошибке `505 — Low battery for install` заряди аккумулятор и повтори установку.
2. **Подключи Sony к Wi-Fi.** Сохрани свою сеть в **Wireless → Access Point Set.**. Чтобы камера держала подключение, установи OpenMemories: Tweak через PMCA и включи **Developer → Enable Wifi**. ADB и Telnet не нужны.
3. **Подготовь Windows.** Распакуй ZIP целиком. Один раз запусти `Install camera.cmd` и подтверди запрос Windows. После этого запускай `App/SonyWifiWebcam.App.exe` обычным способом.
4. **Свяжи камеру с ПК.** На Sony открой **ILCE WiFi Pair** и нажми центр колеса. В приложении Windows введи IP **без `:8080`** и шестизначный код с экрана камеры, затем нажми **Подключить**. Код живёт 90 секунд. Если истёк, снова нажми центр колеса.
5. **Включи веб-камеру.** Когда появится превью, нажми **Включить веб-камеру** и выбери **Sony WiFi Webcam** в настройках видео своего приложения. Микрофон выбери отдельно. Не закрывай оба приложения во время работы. При повторном подключении код не нужен, если адрес и привязка не менялись.

## Питание и охлаждение

- Для долгих созвонов используй питание от розетки через совместимую **обманку аккумулятора NP-FW50 с подходящим стабилизированным блоком питания**, например [Sony AC-PW20](https://www.sony.co.uk/electronics/support/e-mount-body-ilce-5000-series/ilce-5000l/specifications).
- Следи за температурой и оставляй вокруг камеры место для воздуха. При предупреждении о перегреве останови поток, выключи камеру и [дай ей остыть](https://helpguide.sony.net/gbmig/44879441/v1/en/contents/TP0000226799.html). Не отключай температурную защиту.
- Используй доверенную локалку: поток не шифруется. Не пробрасывай порт 8080 в интернет.

[Сборка APK](camera/BUILD.md) · [Сборка для Windows](windows/README.md) · [Сторонние компоненты](THIRD_PARTY_NOTICES.md)
