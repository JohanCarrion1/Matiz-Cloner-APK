# APK Cloner

Aplicación Android (Kotlin + Material 3, sin root) que clona apps instaladas:
cambia el `applicationId` (p. ej. `.clone`), renombra la app a **"… (Clon)"**,
combina los APK divididos (splits) en un solo APK, lo re-firma con un keystore
propio y permite instalarlo **junto a la original**. También puede extraer los
APK originales como copia de seguridad.

## Entregables

| Archivo | Descripción |
|---|---|
| `app-debug.apk` | APK debug firmado (Android Debug) — para probar |
| `app-release.apk` | APK release **firmado** con `app-release-keystore.jks` |
| `app/` | Proyecto fuente completo (Android Studio / Gradle) |
| `README.md` | Este archivo (instrucciones de instalación) |

## Cómo clonar una app

1. Instala y abre **APK Cloner**.
2. Concede los permisos que pida (almacenamiento en Android ≤ 9,
   "instalar apps desconocidas" al instalar el clon).
3. Toca la app que quieras clonar.
4. Revisa/ajusta el **sufijo del paquete** (por defecto `.clone`; se incrementa
   automáticamente a `.clone2`, `.clone3`… si ya existe). Verás el paquete
   previsto en pantalla.
5. Pulsa **Clonar**. Verás el progreso: fusión de APKs → manifiesto → firma.
6. El resultado se guarda en **`Download/APKCloner/<nombre>_clon.apk`** y se
   muestra un diálogo con **Instalar**.
7. Pulsa **Instalar** → confirma el diálogo del sistema. El clon convive con la
   original (mismo icono base, nombre "… (Clon)", paquete distinto).

**"Extraer todas"** hace una copia de seguridad de los APK originales en
`Download/<paquete>/` (no clona).

## Compilar desde el código

Requisitos: JDK 17, Android SDK (plataforma 34 + build-tools), Gradle 8.7
(incluido el wrapper).

```bash
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease    # app/build/outputs/apk/release/app-release.apk (firmado)
./gradlew testDebugUnitTest  # tests JVM (pipeline, parcheo de manifiesto, alineado)
```

> Nota para la entrega: este entorno era ARM64; para ejecutar `aapt2` (x86-64)
> se usó emulación qemu-user y `android.aapt2FromMavenOverride` en
> `gradle.properties`. En un equipo normal esto no hace falta (se puede quitar
> esa línea).

## Instalación en el móvil (sideload)

1. Copia `app-release.apk` (o `app-debug.apk`) al teléfono.
2. En *Ajustes → Seguridad* (o al abrirlo) permite **"Instalar apps de orígenes
   desconocidos"** / **"Instalar apps desconocidas"** para el gestor de
   archivos o el navegador.
3. Abre el APK y pulsa **Instalar**.
4. Requiere Android 8.0 (API 26) o superior.

## Qué hace técnicamente (pipeline)

1. **Fusión de splits**: `ApkBundle.loadApkDirectory` + `mergeModules` de
   ARSCLib combina base + config/feature splits en un único APK.
2. **Parcheo del manifiesto binario** (ARSC/AXML):
   - `package` → paquete original + sufijo.
   - `android:label` de `<application>` → etiqueta + `" (Clon)"` (incluye
     etiquetas por recurso `@string/...`).
   - Se elimina `sharedUserId`, `testOnly`, `split`, `isSplitRequired`,
     `requiredSplitTypes`, `splitTypes`.
   - Se reescriben `authorities` de `<provider>`, permisos propios
     (`<permission>`, `uses-permission`, `permission` de componentes) y
     `<queries><package>` cuando empiezan por el paquete original
     (sustitución por límites de segmento: nunca toca nombres de clases
     como `.MainActivity`).
   - Se eliminan `meta-data` de Play (`com.android.vending.*`,
     `com.android.stamp.*`).
3. **Re-firma**: v1+v2+v3 con el keystore incluido en `app/src/main/assets/`.
4. **Alineado ZIP** propio: `.so` sin comprimir y alineados a 16 KiB
   (páginas de 16 KB de Android 15+); resto a 4 bytes. `apksig` conserva la
   alineación (`setAlignmentPreserved`).
5. **Guardado** en `Download/APKCloner/` vía MediaStore (sin permisos en
   Android 10+) e **instalación** con `PackageInstaller`.

## Limitaciones conocidas

- Algunas apps construyen autoridades/permisos **con cadenas hardcodeadas** en
  su código (no en el manifiesto); esas referencias no se pueden detectar y el
  clon puede fallar al ejecutar ese módulo (inherente a este método).
- La fusión ocurre en memoria: en apps muy grandes (varios GB de APKs) puede
  fallar por `OutOfMemoryError`; en ese caso, usar la extracción individual.
- Ciertas validaciones de firma/Play Integrity de apps muy protegidas pueden
  detectar el clon (esperado).

## Keystore

- **Clonación**: `app/src/main/assets/cloner.keystore`
  (alias `cloner`, contraseñas `cloner123`) — bundled a propósito para poder
  re-firmar en el dispositivo. **No usar para apps productivas.**
- **Release de esta app**: `app-release-keystore.jks`
  (alias `apkcloner`, contraseñas `apkcloner123`) — solo para firmar este APK;
  sustituir por un keystore propio para publicar.

## Tests

`app/src/test/` (JUnit, JVM puro):

- `ManifestPatcherTest` — sustitución de paquete por límites de segmento y
  validación del sufijo.
- `ZipAlignerTest` — alineado real de cabeceras ZIP locales.
- `ClonePipelineTest` — fin a fin con APKs sintéticas (aapt2): parcheo completo
  del manifiesto, fusión de split, firma v1/v2 verificable con `ApkVerifier`,
  alineado de `.so`, y clonado de la APK real de esta app.

## Licencias y atribución

- **ARSCLib** (`io.github.reandroid:ARSCLib`, Apache-2.0) — lectura/escritura
  de resources.arsc y manifiesto binario.
- **apksig** (`com.android.tools.build:apksig`, Apache-2.0) — firma de APKs.
- El algoritmo de fusión de splits y el manejo del manifiesto siguen el diseño
  de **APKEditor** (REAndroid, Apache-2.0) — https://github.com/REAndroid/APKEditor
