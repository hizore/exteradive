# ExteraDive

Форк [exteraless](https://github.com/exteraless/exteraless) — приложение Android.
Пакет `org.divelite.messenger`, бренд «exteradive». Пункт **Функции DiveLite**
(Настройки → exteradive → Прочее) объединяет автоответ, сохранение удалённых
сообщений, значки и серии, подарки NFT, показ локации набора, @all и
split-mentions, кодек звука и качество голосовых, «Отключить анимации».
Остальные функции exteraless (оформление, чаты, PillStack с погодой и т.п.)
находятся в соседних разделах настроек.

API id/hash берутся из `local.properties` / переменных окружения
(`TELEGRAM_APP_ID`, `TELEGRAM_APP_HASH`). Получи свои ключи на
https://my.telegram.org (API development tools) — значение по умолчанию в этом
репозитории оставлено пустым-заглушкой и не работает.

## Структура

- `TMessagesProj/` — основной модуль Android-приложения.
- `TMessagesProj_Modules/` — вспомогательные media3/экспериментальные модули.
- `local.properties` — путь к SDK и личные ключи (образец приведён ниже).
  В репозитории файла нет и он не коммитится.
- `APK/` — релизные артефакты (`exteradive-arm64-v8a.apk`,
  `exteradive-armeabi-v7a.apk`), в репозиторий не попадают.

Нативные зависимости и часть Android-модулей подключены как Git-подмодули.
После клонирования или обновления выполните `git submodule update --init` в корне
репозитория. Локальные исключения хранятся в `.git/info/exclude`; CI не используется.

## Требования

- JDK **21** (Temurin/OpenJDK).
- Android SDK с `compileSdk 37` (minor 2), `buildTools 36.0.0`,
  `ndk 27.2.12479018` и `cmake 3.22.1`.
- Запускать Gradle через wrapper (`gradle/wrapper/gradle-wrapper.jar`).
- Python **3.11** с `Cython==3.0.11`. При необходимости укажите путь к
  интерпретатору в `CHAQUOPY_BUILD_PYTHON` (окружение или `local.properties`).
  Библиотеки движка и Java-обработчик прокси собираются из закреплённого подмодуля:
  `git submodule update --init TMessagesProj/chaquopy`.
- `local.properties` в корне со строками:
  ```
  sdk.dir=F:\\AndroidSdk
  TELEGRAM_APP_ID=YOUR_API_ID
  TELEGRAM_APP_HASH=YOUR_API_HASH
  MAPS_API_KEY=YOUR_GOOGLE_MAPS_API_KEY
  GLYPH_API_KEY=test
  KEYSTORE_PASS=android
  ALIAS_NAME=androidkey
  ALIAS_PASS=android
  ```
- Подпись релиза: `TMessagesProj/config/release.keystore` (DN `CN=DiveLite`,
  алиас `androidkey`, пароль `android`). Файл в репозиторий не коммитится.

## Сборка

Оба подписанных APK для установки:

```powershell
.\Tools\build-release-apks.ps1
```

Скрипт запускает Gradle отдельно для `arm64-v8a` и `armeabi-v7a`, чтобы в каждый APK
попал Python-движок нужной архитектуры. Проверяет подпись DiveLite, пакет, версию,
ABI, библиотеки Python, строковые ресурсы и совпадение DEX. Сохраняет файлы с
версией в имени в уже существующем каталоге `APK/`, ничего не перезаписывая.
Ключ `-AssetNames` сохраняет имена для GitHub Releases; скрипт не публикует файлы.
Для контрольной сборки одного ABI без публикации:

```powershell
$env:NATIVE_TARGET = "arm64-v8a"
java -cp "gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain `
  "-Dorg.gradle.jvmargs=-Xmx3500m -XX:MaxMetaspaceSize=768m" --no-configuration-cache :TMessagesProj:assembleRelease

# отдельный ABI:
$env:NATIVE_TARGET = "armeabi-v7a"  # повторить команду выше
```

Контрольный файл находится в `TMessagesProj/build/outputs/apk/release/exteradive-<abi>.apk`.

`build.gradle` поддерживает локальные env-переменные: `BUILD_TIMESTAMP`,
`COMMIT_ID`, `KEYSTORE_PASS`, `ALIAS_NAME`, `ALIAS_PASS`, `TELEGRAM_APP_ID`,
  `TELEGRAM_APP_HASH`, `MAPS_API_KEY`, `GLYPH_API_KEY`.

## Плагины

Движок Python по умолчанию выключен. Включить его можно в **Настройки → exteradive → Плагины**.
Файлы `.plugin`, `.elyx` и `.eaf` можно открыть в чате, в файловом менеджере
или выбрать через «Установить из файла».
Установка и разрешения подтверждаются вручную. Безопасный режим запускает
приложение без загрузки плагинов.

## Pill Stack

В **Настройки → exteradive → Оформление → Плашки** есть два независимых тумблера.
**Горизонтальная прокрутка** добавляет свайп влево и вправо к вертикальному.
**Плашки в одной полосе** показывает рядом столько плашек, сколько помещается;
остальные доступны на соседних страницах. Оба тумблера по умолчанию выключены.

## Обновления в приложении

**Настройки → exteradive → Обновления** проверяют последний стабильный релиз
в [GitHub Releases](https://github.com/hizore/exteradive/releases/latest).
Автопроверка выключена по умолчанию. Если её включить, приложение проверяет
обновления один раз при новом запуске (после ввода кода-пароля, если он запрошен).
При сворачивании автопроверка отменяется и не повторяется при возврате из фона.
Ошибка автопроверки не показывает окно; в ручной проверке запрос можно повторить.
Если GitHub API недоступен, проверка может взять метаданные со страницы последнего
стабильного релиза на `github.com`. При временном сбое загрузки APK приложение
повторяет запрос один раз и, когда известен ID файла, пробует GitHub API для
получения новой ссылки на CDN. Оба маршрута используют текущее подключение и VPN.
Если VPN не пропускает CDN GitHub, скачивание не завершится.
APK скачивается по запросу пользователя, а установку нужно подтвердить в системном
установщике Android.

Пилюля «Обновления» в Pill Stack открывает ту же шторку и запускает ручную
проверку. В сохранённой раскладке её можно включить в **Оформление → Плашки**.

Шторка обновления показывает установленную и доступную версии с номерами сборок,
размер APK и до пяти пунктов «Что нового» (при ответе API). В описании релиза используйте заголовок
`## Что нового` (или `## What's New`) и короткий список; таблицы APK, хеши и
инструкции по установке в краткое описание не попадают.

Для OTA укажите `versionCode` APK в теге `v<версия>-<versionCode>` и приложите к
стабильному релизу оба файла: `exteradive-arm64-v8a.apk` и
`exteradive-armeabi-v7a.apk`. Не меняйте имена и подпись APK. Приложение берёт
ABI из установленного APK и не скачивает APK другого ABI, если нужного в релизе
нет. Перед установкой проверяются размер и SHA-256 из GitHub, пакет, версия и её код,
подпись и ABI скачанного APK.

## Пуш-уведомления

ExteraDive использует отдельный Firebase-проект. Для работы пушей нужно:

1. Создать свой Firebase-проект, скачать `google-services.json` и положить в
   `TMessagesProj/`. Файл не коммитить.
2. В Console: *Project settings → Service accounts → Generate new private key*, сохранить JSON.
3. Загрузить JSON на [my.telegram.org](https://my.telegram.org) → *API development tools* → твоё приложение → *Push notifications*.
   Без этого сервер отвечает `APP_PUSH_APIKEY_MISSING`, и пуши не дойдут.
4. В настройках приложения: Настройки → exteradive → Основные → Уведомления
   выбрать тип сервиса (Google FCM или microG), перезапустить приложение.

Оба типа — Google FCM и microG — используют один и тот же провайдер
`GooglePushListenerServiceProvider`; настройка влияет только на обнаружение
Google Play Services / microG.

## Заметки для contribute'ров

- Сохранять сайд-меню и стандартный вид списка чатов. Вариант MD3 Expressive
  включается отдельно: **Настройки → exteradive → Оформление → Material Design 3 → MD3 список чатов**.
  По умолчанию он выключен и не зависит от переключателя «MD3 чат».
- Все DiveLite/DiveGram-фичи должны жить в одном пункте «Функции DiveLite»
  (Настройки → exteradive → Прочее).
- Чат «Избранное» (Saved Messages) не показывает DiveGram badge/стрик ни в
  списке, ни в шапке, ни в пузырях сообщений.
- Никогда не упоминайте значки (badges) в сообщениях коммита.
- Стиль коммита: `exteradive: <краткое описание>` (используется русский).
- Скрытые строки в настройках — индекс сентинел `-1`.
