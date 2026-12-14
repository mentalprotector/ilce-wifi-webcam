<p align="center">
  <img src="docs/app-icon.svg" alt="" width="72" height="72">
</p>

<h1 align="center">ILCE WiFi Webcam</h1>

<p align="center">Подключай Sony α5000 (ILCE-5000) к Windows как веб-камеру по Wi-Fi.</p>

<p align="center">
  <a href="https://github.com/mentalprotector/ilce-wifi-webcam/releases/download/v0.10.0-beta.2/Sony-WiFi-Webcam-0.10-Beta.2-Windows-x64.zip"><strong>Windows x64</strong></a>
  · <a href="https://github.com/mentalprotector/ilce-wifi-webcam/releases/download/v0.10.0-beta.2/ILCE-WiFi-Webcam-0.10-Beta.2.apk"><strong>APK для Sony</strong></a>
  · <a href="https://github.com/mentalprotector/ilce-wifi-webcam/releases/tag/v0.10.0-beta.2">0.10 Beta 2</a>
</p>

<p align="center"><a href="README.md">English</a> · <strong>Русский</strong></p>

<p align="center">
  <img src="docs/windows-preview.png" width="920" alt="Тёмное окно ILCE WiFi Webcam: широкое превью, состояние камеры и показатели потока">
  <br>
  <sub>Новое окно Windows с тестовой картинкой.</sub>
</p>

## Что получилось

**1024 × 768, 23 кадра/с при 8,3 Мбит/с.** Такие значения показал приёмник в одном сеансе с Sony α5000. В 0.9 получалось около 17 кадров/с в среднем. Фактическая скорость зависит от сцены, настроек и сети.

- **На Sony сразу видно живое превью.** Приложение показывает `Ready`, когда камера готова принять подключение, и `Connected`, когда ПК получает поток. Физическая кнопка **MENU** открывает **Wi-Fi / Focus / Stream**; повторное нажатие возвращает к превью.
- **Фокус, плавность и детализация под рукой.** В **Focus** видны режимы, которые поддерживает камера в текущей сессии, в том числе **MF**, если Sony его предлагает. В **Stream** выбери **Motion**, **Balanced** или **Detail**. Новый профиль применяется после отключения приёмника; текущую трансляцию меню не прерывает.
- **На ПК превью занимает почти всё окно.** IP и код находятся в **Camera settings**, параметры потока видны снизу. Приёмник не копит старые кадры, а виртуальная камера держит последний кадр при коротких сбоях чтения.

## Быстрый старт

**Понадобятся:** Sony α5000, USB-кабель с передачей данных, доверенная локальная сеть и Windows 11 x64 (22H2 или новее) с [.NET Desktop Runtime 10 x64](https://dotnet.microsoft.com/en-us/download/dotnet/10.0#runtime-desktop-10.0).

1. **Установи APK на Sony.** Заряди камеру, подключи её по USB и открой [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE/releases/latest). Выбери **Install app → Open apk… → Install selected app**. Если утилита не видит Sony, выбери на камере **USB Connection → Mass Storage**. При ошибке **505 / Low battery for install** заряди аккумулятор и повтори установку.
2. **Подключи Sony к роутеру.** Сохрани сеть через **Wireless → Access Point Set.** Sony использует Wi-Fi 2,4 ГГц; ПК может быть в той же сети по кабелю. Для постоянного Wi-Fi можно установить [OpenMemories: Tweak](https://github.com/ma1co/OpenMemories-Tweak) и включить **Developer → Enable Wifi**. ADB и Telnet не нужны.
3. **Установи компонент Windows.** Распакуй ZIP целиком. Закрой старый приёмник и приложения, которые используют камеру, запусти `Install camera.cmd` и подтверди запрос Windows. Затем запусти `App/SonyWifiWebcam.App.exe`. Если установщик сообщает, что компонент занят, перезапусти Windows и запусти установщик до запуска приложений с камерой.
4. **Подключись к камере.** Открой **ILCE WiFi Webcam** на Sony, нажми **MENU → Wi-Fi → Show pairing code**. В Windows открой **Camera settings**, введи IP без `:8080` и шестизначный код с Sony. Нажми **Connect**, затем **Enable webcam**. В приложении для созвонов выбери **Sony WiFi Webcam**, а микрофон выбери отдельно.

## Питание и сеть

- Для долгих созвонов подойдёт совместимая **обманка NP-FW50 с регулируемым сетевым блоком питания**. Не закрывай камеру; при предупреждении о температуре останови поток, выключи Sony и [дай ей остыть](https://helpguide.sony.net/gbmig/44879441/v1/en/contents/TP0000226799.html).
- Поток не зашифрован. Используй доверенную локальную сеть и не открывай порт камеры в интернет.

[Сборка APK](camera-quality-lab/camera/BUILD.md) · [Сборка Windows](windows/README.md) · [Изменения](CHANGELOG.md) · [Сторонние компоненты](THIRD_PARTY_NOTICES.md)
