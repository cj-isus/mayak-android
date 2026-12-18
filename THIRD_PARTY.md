# Готовые компоненты

| Компонент | Применение | Источник и лицензия |
|---|---|---|
| jsQR 1.4.0 | Распознавание QR в гостевой версии и личных чатах | [jsQR](https://github.com/cozmo/jsQR) · Apache-2.0 |
| qrcode-generator 2.0.4 | Отображение карточек, пакетов и квитанций | [QR Code Generator](https://github.com/kazuhikoarase/qrcode-generator) · MIT |
| Undertone | Встраивание в музыку и модель звукового канала для тестов | [Исходники на зафиксированном коммите](https://github.com/sparkyniner/undertone/tree/62cf0597a30726c69a4654c7ccccee65dc96bcb9) · [MIT](web/vendor/undertone/LICENSE) |
| esbuild 0.28.2 | Упаковка браузерной версии во время сборки | [esbuild](https://github.com/evanw/esbuild) · MIT |
| CameraX 1.4.2 | Область просмотра и низколатентный анализ кадров Android | [Android Developers](https://developer.android.com/media/camera/camerax) · Apache-2.0 |
| ZXing Core 3.5.3 | Кодирование и распознавание QR | [Исходники ZXing](https://github.com/zxing/zxing/tree/zxing-3.5.3) · Apache-2.0 |
| ggwave 0.4.3 | Акустическое кодирование и декодирование | [Релиз](https://github.com/ggerganov/ggwave/releases/tag/ggwave-v0.4.3), коммит `a38e38b7373f9adf45baf737a104206664b225a1` · [MIT](app/src/main/cpp/vendor/ggwave/LICENSE) |
| Reed-Solomon внутри ggwave | Коррекция ошибок звуковых кадров | [Лицензия компонента](app/src/main/cpp/vendor/ggwave/src/reed-solomon/LICENSE) |

В версии 2.0 модем написан на C++ и компилируется для Android NDK и WebAssembly. Для музыкальных открыток адаптированы music.js, БПФ и контрольная сумма из air.js проекта Undertone. Изменены формат модулей, длины пакетов и обработка синхронизации, оставлен вариант с турбокодом. Тесты используют исходную модель канала из tests/channel.js. Код лицензии сохранён в web/vendor/undertone/LICENSE и разделе приложения «Ещё → О защите и лицензиях». Доступа к сети у модема и музыкального обработчика нет.

Интеграция звука 1.x ориентировалась на [пример ggwave-java](https://github.com/ggerganov/ggwave-java). Проект использует собственный JNI-адаптер для двоичных пакетов и таймера Android.

На дизайн повлияли выбор канала и индикация приёма в [APCS](https://harsharaj-s.github.io/adaptive-physical-communication-system/docs/getting-started/USER_GUIDE.html), диагностика сигнала в [Chirp](https://chirp.hex.dance/), показ прогресса [Decimen](https://decimen.app/receive/) и область захвата источника света в [прототипе ETH Zürich](https://pub.tik.ee.ethz.ch/students/2014-HS/GA-2014-03.pdf#page=25). Оформление и иллюстрация линзы созданы для «Маяка».
