# rd-sipengine

Android AAR с Java-обёртками SWIG `org.pjsip.*`, `libpjsua2.so` и `libc++_shared.so`.
Поддерживаются Android API 26 и выше, ABI `arm64-v8a`, `armeabi-v7a`, `x86` и `x86_64`.
Первый релиз — [v1.0.0](https://github.com/abdusi/rd-sipengine/releases/tag/v1.0.0).

## Подключение через JitPack

В `settings.gradle.kts` приложения добавьте JitPack только для этой библиотеки.

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeModule("com.github.abdusi", "rd-sipengine") }
        }
    }
}
```

В `app/build.gradle.kts` подключите зависимость.

```kotlin
dependencies {
    implementation("com.github.abdusi:rd-sipengine:v1.0.0")
}
```

Для скачивания токен не требуется. Удалите прежние копии JNI и обёрток из приложения,
чтобы избежать дублирования. Разрешения для звонков задаёт приложение. В AAR включены
правила R8 для `org.pjsip.**` и наследников `Account`, `Call` и `Endpoint`.

## Проверка и выпуск

Используйте JDK 17, Android SDK 35 и Build Tools 35.0.0. Из корня проекта выполните

```sh
./gradlew assembleRelease publishReleasePublicationToMavenLocal -PlibraryVersion=v1.0.0
python3 scripts/check_aar.py build/outputs/aar/rd-sipengine-release.aar
```

Для нового выпуска создайте и отправьте новый тег `vX.Y.Z`. [JitPack](https://jitpack.io/#abdusi/rd-sipengine)
собирает тег при первом запросе зависимости через `jitpack.yml`. Версия Maven совпадает с тегом,
включая префикс `v`. GitHub Actions проверяет состав AAR независимо от JitPack.

## Обновление PJSIP

Workflow `build-pjsip.yml` запускается вручную или тегом `pjsip-build*`. Из артефакта
`jniLibs-16kb` перенесите каталоги ABI в `src/main/jniLibs`, а обёртки из `java/org/pjsip`
в `src/main/java/org/pjsip`. Проверяйте изменения в `PjCamera2.java` перед заменой.
Обновляйте JNI и Java из одной сборки. Разные версии SWIG могут вызвать ошибки при загрузке JNI.

Исходное дерево `sip-engine-main` сохранено в первом коммите для сравнения.
Сведения об авторских правах и лицензиях сторонних компонентов остаются в их исходниках.
