# Rain Compatibility Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · Español

Una aplicación root para diagnosticar fallos intermitentes al iniciar Rain. Reintenta una sola vez la obtención de recursos si Android no los devuelve durante el arranque y libera memoria mientras Rain permanece inactivo en segundo plano.

## Requisitos

- Android 16 (API 36) o superior, solo `arm64-v8a` (incluido Android 17 QPR2+). Requiere acceso root en el perfil principal de Android; no hay un límite superior fijo de SDK.
- Rain (`dev.raincord.app`) con módulo LSPatch integrado. La app utiliza el APK instalado para identificar y verificar el módulo integrado y su caché correspondiente sin exigir una versión de Rain ni un hash de APK específicos.

**No actives la inyección de Vector para Rain.** Esta app utiliza el LSPatch integrado de Rain; ejecutar ambos a la vez provocó fallos nativos repetibles al iniciar en pruebas en dispositivo.

## Instalación y actualizaciones

Instala o actualiza el APK firmado desde [GitHub Releases](https://github.com/Android-Mods-Tools/rain-compatibility-tools/releases) o [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager). El paquete no incluye Rain ni su módulo.

1. Abre Rain una vez para generar el caché del módulo integrado.
2. Abre Rain Compatibility Tools y activa **Recuperar recursos faltantes**, concediendo acceso root cuando se solicite.
3. La recuperación entrará en vigor la próxima vez que Rain se inicie normalmente. No es necesario forzar el cierre de Rain ni reiniciar el dispositivo.

**Tras actualizar Rain Compatibility Tools**, ábrelo una vez. Si la recuperación está activada y los hooks instalados son de una versión anterior, la app intentará aplicar los más recientes. Si falla, pulsa **Reintentar** o vuelve a abrir la app.

**Antes de desinstalar Rain Compatibility Tools**, desactiva la recuperación o borra el caché de Rain. Desactivar la recuperación restaura el caché original del módulo a partir del APK instalado de Rain en el siguiente inicio natural.

Borrar el caché de Rain elimina los hooks de recuperación; para seguir usándolos, abre Rain una vez y vuelve a aplicar la recuperación.

## Protección contra fallos

Si detecta **tres fallos de inicio de Rain en menos de dos minutos**, la app pausa automáticamente sus hooks de recuperación de recursos y recorte de memoria para que Rain pueda iniciarse sin ellos. Comprueba `ApplicationExitInfo` para no contar cierres normales como fallos.

- **Restablecimiento manual** — Cuando la pantalla principal muestre **Pausado por protección contra fallos**, pulsa **Restablecer protección contra fallos**. Se aplicará en el siguiente inicio natural de Rain; si solo se guardó la solicitud, el estado pausado permanecerá hasta que Rain la lea.
- **Restablecimiento automático** — Los hooks también se reanudan al detectar una actualización del módulo o de Rain, o un cambio en la huella de compilación del sistema (`Build.FINGERPRINT`).

## Alcance de la recuperación y el recorte de memoria

- **Recuperación de recursos al iniciar** — Solo cuando Android devuelve `null` como `Resources` al crear el `Context` de una Activity, reintenta **el mismo método una vez con los mismos argumentos**. No altera resultados válidos, no trata excepciones como éxitos ni sustituye por `Resources` del sistema.
- **Recorte de memoria en segundo plano** — Ocho segundos después de que Rain pase a segundo plano, comprueba que no haya actividades ni ventanas visibles y solo entonces intenta reducir los cachés de GPU y devolver al sistema la memoria nativa no usada de Scudo, preservando llamadas, conexiones y posición de desplazamiento.

## Diagnóstico y privacidad

**Ver diagnóstico** muestra hasta las últimas 30 entradas del registro actual. El directorio privado `files/raincompat/` de Rain conserva dos registros rotativos (actual y anterior) de unos 32 KB cada uno.

- Registra fases de inicio, resultados de reintentos de recursos, recorte de memoria en segundo plano y activaciones (`crash_guard_blocked`) o restablecimientos (`crash_guard_reset`) de la protección contra fallos, con marca de tiempo y PID.
- También guarda el motivo de salida, código de estado, hora y PID registrados por Android para procesos anteriores de Rain.
- No guarda mensajes, tokens, contenido de pantalla, audio ni trazas de pila.

## Idiomas compatibles

La aplicación es compatible con los 10 idiomas y se integra con los ajustes de idioma por aplicación de Android 13+ (`android:localeConfig`):

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

## Apariencia y visor de licencias

- **Material You** — Usa Material 3 (DayNight). En dispositivos compatibles, Material You (Dynamic Color) adapta los colores al fondo de pantalla por defecto y puede alternarse en la pantalla principal; desactivado o sin soporte, usa el tema azul estándar.
- **Licencias de código abierto** — Lista a pantalla completa que separa la app y las bibliotecas, con búsqueda por nombre, licencia o ID, cambio entre **Texto de la licencia** y **Avisos** y copia del texto mostrado.

## Qué cambia en Rain

La app añade un pequeño hook Kotlin al caché del módulo extraído de Rain en `cache/lspatch/dev.raincord.xposed/`. Al aplicar la recuperación, resuelve dinámicamente los objetivos de hook del framework Android por función, guarda el resultado de forma persistente en el dispositivo y lo incrusta en la carga útil.

Antes de reemplazar el caché mediante renombrado atómico, verifica la integridad del APK de Rain, del módulo integrado y del caché actual, así como su propietario, y nunca sobrescribe modificaciones desconocidas.

El APK instalado de Rain, las credenciales, los mensajes y los servicios del sistema permanecen intactos; no se añade ningún servicio residente ni sondeo periódico.

## Limitaciones

- El fallo intermitente original no ocurre en cada inicio, por lo que no se ha verificado la reducción a largo plazo.
- Los fallos nativos de LSPatch / ART observados previamente quedan fuera del alcance de este reintento de recursos en Java.
- No se puede garantizar la compatibilidad en todos los dispositivos, actualizaciones del sistema o versiones de Rain.

## APK de lanzamiento y ajustes de compilación

- **Ajustes de SDK** — `minSdk 36`, `targetSdk 37`, `compileSdk 37.2`, Android SDK Build Tools `37.0.0`.
- **Tamaño del APK** — NDK y CMake apuntan solo a `arm64-v8a`; solo se conservan los 10 idiomas compatibles (`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`); R8 reduce código y recursos y excluye metadatos innecesarios.
- **JNI** — Las bibliotecas JNI se almacenan sin comprimir (`useLegacyPackaging = false`) para que el proceso de Rain pueda cargarlas directamente.

## Licencia y desarrollo

Esta aplicación se distribuye bajo la [MIT License](../LICENSE).

[Documentación para desarrolladores](development.md) · [Notas de validación](validation.md) · [Entorno de compilación](build-environment.md)

## Apoya el desarrollo

Si este proyecto te resulta útil, puedes apoyar mi trabajo a través de [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoya el desarrollo](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
