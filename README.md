# APK Cloner · Personal

Aplicación Android en Kotlin y Material 3 para crear clones con nombre propio y administrarlos desde **Mis APK**. Android 8.0 o superior; no requiere root. Proyecto de uso personal.

## Uso

1. En **Aplicaciones**, busca una app, por ejemplo WhatsApp.
2. Elige el nombre del clon: `WhatsApp (Clon)`, `WhatsApp Trabajo`, etc.
3. Mantén el identificador sugerido (`.clone`, `.clone2`…) o escribe uno nuevo. La app evita reutilizar el paquete de un clon ya instalado o guardado.
4. Pulsa **Crear clon**. El APK queda en la biblioteca privada persistente. En Android 10+ también se copia automáticamente a `Download/APKCloner/`.
5. Desde **Mis APK**, pulsa **Instalar**. Si hace falta, activa «Permitir desde esta fuente» y vuelve. Android solicita la confirmación final.
6. El menú de cada APK permite abrir la app instalada, exportar otra copia o quitar el archivo de la biblioteca. Quitar un APK no desinstala la app ni elimina las copias en Descargas.

**Importar APK** recupera archivos de versiones anteriores o APK completos seleccionados con el explorador de Android. No admite archivos XAPK/APKS ni instala splits sueltos. El menú superior conserva **Extraer todas**, que guarda los APK originales y sus splits por separado.

En Android 8–9, la biblioteca y la instalación no requieren almacenamiento compartido; al exportar a Descargas se pide permiso de escritura. Si no se concedió, usa «Guardar copia en Descargas» para exportar un clon después de crearlo. No se pide acceso general a todos los archivos.

La biblioteca y las tareas sobreviven a los giros de pantalla. Cierra la clonación antes de forzar la detención de la app; si Android mata el proceso habrá que repetir la operación. Desinstalar APK Cloner elimina su biblioteca privada: conserva las copias de Descargas.

## Actualizaciones y GitHub

- Versión inicial de esta renovación: **1.1.1**.
- `version.properties` define la versión por defecto.
- `-PappVersion=1.1.2` permite generar la siguiente versión.
- `versionCode = major × 1 000 000 + minor × 1 000 + patch` mantiene el orden de actualización.
- **Actions → Build APK → Run workflow**: indica, por ejemplo, `1.1.2`. Activa **publish** para crear una release descargable dentro de este repositorio privado.
- También se compila/publica al subir una etiqueta como `v1.1.2`. Las compilaciones normales ofrecen un solo artefacto con un solo APK release firmado. No se compila ni se distribuye una variante debug en Actions.
- La publicación rechaza versiones iguales o inferiores a las releases existentes. No cambia la visibilidad del repositorio.
- Instala siempre el APK release encima del release anterior. Debug y release no son intercambiables.

La firma release usa el certificado personal fijo de `app/src/main/assets/cloner.keystore` (PKCS12, alias `cloner`, contraseña `cloner123`), que ya estaba incluido para firmar los clones. No se generan claves nuevas en CI. Este certificado distribuido dentro de la app es exclusivamente para este proyecto personal; no es una credencial de producción.

**Importante para migrar desde 1.0:** las últimas compilaciones anteriores generaron un keystore efímero y no lo conservaron en sus artefactos. Android no permite actualizar esas instalaciones con otra firma. Guarda tus APK en Descargas, reinstala APK Cloner una vez e impórtalos; los clones ya instalados no se desinstalan. A partir de 1.1.1, mantén este certificado para poder actualizar sin borrar los datos de APK Cloner.

## Descarga e icono en 1.1.3

**Actions → Build APK → última ejecución correcta → Artifacts → APKCloner-v1.1.3**. GitHub descarga un ZIP con un único archivo: `APKCloner-v1.1.3.apk`. Descomprime el ZIP e instala ese APK. No renombres el ZIP a APK: Android no puede instalarlo ni leer su icono.

El APK incluye iconos PNG de 48, 72, 96, 144 y 192 píxeles para instaladores, y el icono adaptativo para launchers compatibles. Conserva la firma de 1.1.1/1.1.2.

## Corrección de clonación en 1.1.2

Descarga el APK en **Actions → Build APK → última ejecución correcta → Artifacts → APKCloner-v1.1.2**. Descomprime e instala `APKCloner-v1.1.2.apk` (sin `debug`) para mantener la firma de 1.1.1.

El alineador trabaja por bloques de 64 KiB con un archivo temporal y libera los módulos de recursos antes de firmar. Una prueba procesa dos entradas de 96 MiB en un proceso limitado a 48 MiB. La clonación usa un servicio en primer plano de tipo `dataSync`, una ventana con la etapa actual y una notificación; al finalizar guarda en la biblioteca y ofrece instalar. Las notificaciones son opcionales y se solicitan al clonar en Android 13+.

El menú **Diagnóstico de clonación** permite copiar el resultado o la última etapa registrada. La compatibilidad de Alibaba u otras apps concretas requiere probarlas en el dispositivo, y no se garantiza que sus verificaciones de firma acepten el clon.

## Compilar y verificar

JDK 17, Android SDK 34, build-tools 34.0.0 y Python 3. Configura `ANDROID_HOME` o un `local.properties` local (no se versiona).

```sh
./gradlew assembleDebug assembleRelease testDebugUnitTest lintDebug
./gradlew -PappVersion=1.1.2 assembleRelease
```

Actions tiene un solo trabajo: compila el release, verifica su firma, alineado, nombre e iconos PNG y ofrece únicamente ese APK. Las pruebas permanecen en el código para ejecutarlas durante el desarrollo, sin generar compilaciones ni descargas adicionales en Actions. Los APK de pruebas se generan con `aapt2` a partir de los manifiestos de `app/src/test/fixtures`; no dependen de archivos binarios ausentes.

Las versiones anteriores se comprobaron en Android 14 y Android 15. Las pruebas instrumentadas se pueden ejecutar durante el desarrollo con `connectedDebugAndroidTest` o `-PtestRelease=true connectedReleaseAndroidTest`.

Las pruebas verifican cambio de paquete, nombres personalizados en application/activities/aliases, preservación de nombres de clases, fusión de splits, eliminación de flags que impiden instalar, firmas v1/v2 y alineado de librerías. Incluyen el clonado de la propia app cuando se compila antes de ejecutar los tests.

## Arquitectura y permisos

- `MainViewModel`: estado y operaciones fuera del hilo de interfaz; conserva el trabajo durante cambios de configuración.
- `CloneLibrary`: APK privados duraderos y metadatos con escritura atómica; independientes de la caché y de la copia exportada.
- `CloneManager` / `ClonePipeline`: lectura de todos los APK de la app, fusión, parcheo, alineado y firma.
- `InstallManager` / `InstallResultActivity`: sesiones de `PackageInstaller`, consentimiento del usuario y resultados específicos; limpieza de sesiones fallidas.
- `QUERY_ALL_PACKAGES`: lista de aplicaciones y detección de paquetes ya instalados.
- `REQUEST_INSTALL_PACKAGES`: instalación iniciada por el usuario.
- `WRITE_EXTERNAL_STORAGE` hasta API 28: exportaciones a Descargas. Android 10+ usa MediaStore y la importación usa el selector del sistema.
- Sin permiso de Internet; sin cuentas, anuncios o analítica. Copias de seguridad automáticas deshabilitadas para no restaurar índices sin sus APK.

## Compatibilidad

Los clones empiezan sin los datos privados ni sesiones del original. No se garantiza que WhatsApp u otras apps acepten un cambio de paquete o certificado; las referencias codificadas en DEX, Play Integrity o verificaciones del servidor pueden impedir su funcionamiento. La app no intenta eludir esas verificaciones.

Las apps grandes necesitan espacio para el proceso, la biblioteca y la copia en Descargas. ARSCLib fusiona recursos en memoria, por lo que las apps de gran tamaño pueden superar la memoria disponible. No se omiten splits ilegibles: se informa del error.

## Licencias

ARSCLib (REAndroid, Apache-2.0), apksig (Android, Apache-2.0), dexlib2 (smali, BSD), Guava (Apache-2.0), AndroidX y Material Components. El proceso de fusión sigue el diseño de APKEditor (REAndroid, Apache-2.0).

## Iconos e instalación en 1.1.4

Las tarjetas de Mis APK cargan el icono desde el archivo guardado, sin sustituirlo por el logotipo de APK Cloner. Funciona también con la biblioteca de versiones anteriores.

La pantalla de instalación presenta la app seleccionada y abre el instalador del sistema mediante una URI con permiso temporal de lectura. Al comprobar que el paquete se ha instalado o actualizado, ofrece Abrir y Cerrar. Si no se completa, muestra un resultado y permite usar la instalación alternativa por sesión. El diagnóstico incluye los resultados que devuelve Android.

Para verificar esta ruta durante el desarrollo, Run workflow permite activar «Comprobar instalación en Android»: realiza pruebas con el APK firmado dentro del mismo trabajo y no publica archivos adicionales. La descarga habitual sigue siendo únicamente el APK release.

## Compatibilidad y actualizaciones en 1.1.5

La opción **Compatibilidad avanzada**, activada por defecto, adapta constantes exactas del paquete, identificadores de proveedores, permisos propios y URI content:// en el código DEX. Se conservan los nombres y tipos de clases, incluidos los utilizados mediante reflexión. Los DEX se procesan individualmente, después de liberar los recursos de fusión. Se puede desactivar esta opción y volver a crear el clon si una app no admite el modo. No se modifican verificaciones de firma, servicios externos ni bibliotecas nativas.

Cada APK se verifica con apksig antes de guardarlo. En Mis APK, **Analizar APK** muestra arquitecturas, Android mínimo, certificado y conflictos de proveedores. La instalación comprueba también la arquitectura y la compatibilidad de firma con una instalación existente.

`signing.properties` fija el certificado SHA-256 de las actualizaciones. `preBuild` rechaza un keystore diferente; Actions comprueba además el certificado, paquete y versión del APK final antes de entregarlo. Tanto debug como release usan el certificado retenido. **Acerca de** muestra la firma de la instalación actual. El hash del ZIP/APK cambia al cambiar el contenido; ese hash no es el certificado de firma.

La verificación opcional de Android instala el release 1.1.4, guarda una entrada real en la biblioteca y un marcador de preferencias, actualiza con `adb install -r` a la nueva versión y comprueba que los datos y la fecha de primera instalación se conservan. También lanza un clon de prueba que falla si las referencias fijas de paquete o proveedor no se adaptaron.

Las versiones release auditadas 1.1.1, 1.1.3 y 1.1.4 comparten el certificado fijado. No es posible actualizar una instalación antigua firmada con una clave privada distinta sin disponer de esa clave.
