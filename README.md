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
  `ndk 27.2.12479018`.
- Запускать Gradle через wrapper (`gradle/wrapper/gradle-wrapper.jar`).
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

Один запуск Gradle компилирует код и обрабатывает ресурсы сразу для двух ABI. Скрипт проверяет подпись DiveLite, пакет, версию, ABI, строковые ресурсы и совпадение DEX, затем обновляет файлы в `APK/`.
Для контрольной сборки одного ABI без публикации:

```powershell
$env:NATIVE_TARGET = "arm64-v8a"
java -cp "gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain `
  "-Dorg.gradle.jvmargs=-Xmx3500m -XX:MaxMetaspaceSize=768m" :TMessagesProj:assembleRelease

# отдельный ABI:
$env:NATIVE_TARGET = "armeabi-v7a"  # повторить команду выше
```

Контрольный файл находится в `TMessagesProj/build/outputs/apk/release/exteradive-<abi>.apk`.

`build.gradle` поддерживает локальные env-переменные: `BUILD_TIMESTAMP`,
`COMMIT_ID`, `KEYSTORE_PASS`, `ALIAS_NAME`, `ALIAS_PASS`, `TELEGRAM_APP_ID`,
`TELEGRAM_APP_HASH`, `MAPS_API_KEY`, `GLYPH_API_KEY`.

## Обновления в приложении

**Настройки → exteradive → Обновления** проверяют последний стабильный релиз
в [GitHub Releases](https://github.com/hizore/exteradive/releases/latest).
Автопроверка выключена по умолчанию. APK скачивается по запросу пользователя;
установку нужно подтвердить в системном установщике Android.
Переключатель в меню номера версии управляет той же настройкой. После включения
клиент проверяет релизы сразу, затем не чаще раза в час, пока открыт. После ошибки
следующая попытка — через 15 минут. Каждый новый релиз предлагается автоматически
один раз; ручная проверка доступна в любое время.

Пилюля «Обновления» в Pill Stack открывает ту же шторку и запускает ручную
проверку. В сохранённой раскладке её можно включить в **Оформление → Плашки**.

Шторка обновления показывает установленную и доступную версии с номерами сборок,
размер APK и до пяти пунктов «Что нового». В описании релиза используйте заголовок
`## Что нового` (или `## What's New`) и короткий список; таблицы APK, хеши и
инструкции по установке в краткое описание не попадают.

Для OTA укажите `versionCode` APK в теге `v<версия>-<versionCode>` и приложите к
стабильному релизу оба файла: `exteradive-arm64-v8a.apk` и
`exteradive-armeabi-v7a.apk`. Не меняйте имена и подпись APK. Приложение берёт
ABI из установленного APK и не скачивает APK другого ABI, если нужного в релизе
нет. Перед установкой проверяются размер и SHA-256 из GitHub, пакет, код версии,
подпись и ABI скачанного APK.

## Общие градиенты профиля

В **Мой профиль → Цвет градиента → Скопировать для публикации** можно получить
код градиента из двух–четырёх точек. В нём только числовой Telegram ID, цвета из
предпросмотра и координаты точек. Там же можно скопировать запрос на снятие
с публикации. Оба запроса нужно отправлять администратору со своего аккаунта
Telegram. «Применить» меняет только локальный фон, ничего не отправляя.

Исходный `gradients.json` хранится в отдельном приватном репозитории
`hizore/exteradive-profile-gradients`. На текущем тарифе Pages недоступен для
приватного репозитория, поэтому [витрина](https://hizore.github.io/exteradive-profile-catalog/gradients.json)
публикует только проверенный снимок в GitHub Pages, не добавляя его в историю
публичного Git. Снимок может скачать любой; удаление записи обновляет витрину,
но не удаляет уже скачанные копии и историю приватного репозитория.

ExteraDive загружает общий снимок при входе в приложение и обновляет его каждый
час, пока приложение открыто. В запросе нет Telegram ID и информации о том,
какие профили открыты. Без сети кэш используется не дольше суток. Опубликованные
цвета не перекрашиваются под тему зрителя; локальная замена имеет приоритет.

Для администратора: до публикации проверьте согласие и сравните ID реального
отправителя сообщения в Telegram с ID из кода. Для отзыва так же проверьте ID
отправителя, а не подпись, скриншот или пересланное сообщение.

```powershell
.\Tools\profile-gradients\publish.ps1 -VerifiedUserId '123456789' -ExportFile '.\gradient.json'
.\Tools\profile-gradients\publish.ps1 -VerifiedUserId '123456789' -Remove
```

Скрипт обновляет приватный источник с проверкой версии файла и запускает Pages.
Workflow использует ключ только на чтение, привязанный к одному репозиторию.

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
