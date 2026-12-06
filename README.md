# Suricata Family

<p align="left">
  <img src="docs/img/icono-suricata.png" alt="Logo de Suricata Family" width="128" height="128">
</p>

[![Release](https://img.shields.io/github/v/release/ApostolWario/SuricataFamily?label=Release&logo=github&color=5CE6A0&style=flat-square)](https://github.com/ApostolWario/SuricataFamily/releases/latest)
[![Descargas](https://img.shields.io/github/downloads/ApostolWario/SuricataFamily/total?label=Descargas&logo=github&color=8344F2&style=flat-square)](https://github.com/ApostolWario/SuricataFamily/releases)
[![Licencia GPL-3.0](https://img.shields.io/github/license/ApostolWario/SuricataFamily?label=Licencia&logo=gnu&logoColor=white&color=60A5FA&style=flat-square)](LICENSE)
[![Lenguaje principal](https://img.shields.io/github/languages/top/ApostolWario/SuricataFamily?logo=kotlin&logoColor=white&color=7F52FF&style=flat-square)](https://github.com/ApostolWario/SuricataFamily)
[![Android 7.0+](https://img.shields.io/badge/Android-7.0%2B%20%28API%2024%29-3DDC84?logo=android&logoColor=white&style=flat-square)](https://github.com/ApostolWario/SuricataFamily/releases/latest)
[![Cloudflare Workers + D1](https://img.shields.io/badge/Cloudflare-Workers%20%2B%20D1-F38020?logo=cloudflare&logoColor=white&style=flat-square)](docs/MANUAL_CLOUDFLARE.md)
[![Cifrado E2EE](https://img.shields.io/badge/E2EE-AES--256--GCM-5CE6A0?logo=letsencrypt&logoColor=white&style=flat-square)](docs/ARQUITECTURA.md)
[![Web oficial](https://img.shields.io/badge/Web-GitHub%20Pages-8344F2?logo=githubpages&logoColor=white&style=flat-square)](https://apostolwario.github.io/SuricataFamily/)

Aplicación Android privada y ligera (1,9 MB) para compartir la ubicación en vivo entre los miembros de tu familia en un mapa interactivo, con **cifrado de extremo a extremo (AES-256-GCM)** sobre tu propio servidor gratuito en **Cloudflare Workers + D1**.

Sin VPN, sin suscripciones y sin librerías nativas. **Requisito básico:** contar con una **cuenta gratuita de Cloudflare** (sin tarjeta; solo la necesita quien actúa como Admin — los demás miembros se unen escaneando el QR sin crear cuenta).

## Funcionalidades principales

- **Mapa familiar en vivo, burbuja de estado y pausa temporal**: mapa OpenStreetMap a pantalla completa con pines circulares, **burbuja de estado sobre tu pin (máx. 60 caracteres)**, **pausa temporal de emisión (`15m`, `30m`, `1h`, `6h`, `8h`, `24h` o sin límite) con reactivación automática**, chips rápidos por miembro y apertura directa en apps de mapas.
- **Chat cifrado E2EE (grupal e individual 1 a 1)**: chat familiar grupal cifrado con `AES-256-GCM` y chats privados 1 a 1 con aislamiento criptográfico **ECDH P-256**, compartición rápida de ubicación (`📍`), historial en SQLite local y notificaciones locales en segundo plano.
- **Avatares personalizables (E2EE)**: iniciales personalizadas, cualquier emoji o foto de la galería con colores libres de fondo y borde (paleta, deslizadores RGB y `#Hex`), sincronizados cifrados con la familia y personalizables también por miembro.
- **Cifrado de conocimiento cero**: nombres, avatares, burbujas de estado, mensajes de chat y coordenadas se cifran exclusivamente en el teléfono (`AES-256-GCM` / `ECDH P-256`, claves protegidas en `AndroidKeyStore`). El servidor nunca recibe las claves.
- **Invitaciones QR de un solo uso**: roles automáticos (**Admin** / **Cliente**), códigos QR en ventana emergente que se cierra automáticamente al completarse la vinculación y enlaces `suricata://join` (o tokens `SURICATA1-…`) válidos durante 15 minutos y para un único uso.
- **Asistente Cloudflare en 1 toque**: genera el API Token preconfigurado con los 3 permisos ya marcados (`Workers Scripts`, `D1`, `Account Settings`), lo pega automáticamente al volver del navegador, registra un **subdominio `workers.dev` único automático** (marca de tiempo UTC + sufijo aleatorio con reintentos para cuentas nuevas sin colisiones), despliega Worker + D1 en segundos y ofrece acceso directo para revocar el token temporal al terminar.
- **Protección con PIN y splash de Suricata**: bloqueo opcional con PIN de 4 dígitos (`PBKDF2-HMAC-SHA256`, `FLAG_SECURE` y auto-bloqueo al volver de segundo plano) más pantalla de inicio con el logo de Suricata.
- **Segundo plano silencioso, widget y respaldo**: sincronización silenciosa por defecto sin notificación fija (con modo continuo de 60 s opcional en Ajustes), widget **Familia en línea**, estado del servidor en vivo y copias de seguridad cifradas `.suricatabak`.
- **Multi-idioma nativo**: soporte integrado para **Español, English, Português y Français** con detección automática del sistema y cambio instantáneo en **Ajustes → Aplicación → Idioma** (y ajustes por app en Android 13+).

## Documentación

- **[Manual de despliegue en Cloudflare Workers + D1](docs/MANUAL_CLOUDFLARE.md)**: guía paso a paso (desde el navegador sin terminal o con Wrangler CLI) para crear la base D1, aplicar `worker/schema.sql`, desplegar `worker/src/index.js`, configurar el binding `DB` y conectar la app.
- **[Documentación técnica y arquitectura](docs/ARQUITECTURA.md)**: modelo criptográfico E2EE, esquemas JSON cifrados, contrato completo de la API REST, esquema de D1 y SQLite local, sincronización en segundo plano y compilación Android.

## Inicio rápido

> **Requisito básico:** tener una **cuenta gratuita de Cloudflare** ([dash.cloudflare.com](https://dash.cloudflare.com), sin tarjeta de crédito). Solo el **Admin** que despliega el servidor la necesita; el resto de la familia se une escaneando el QR.

1. Descarga e instala el APK desde [GitHub Releases](https://github.com/ApostolWario/SuricataFamily/releases/latest) (Android 7.0+).
2. En el primer teléfono (Admin): abre **Conexión** → pulsa **Asistente automático Cloudflare (API Token)** → toca **⚡ Crear API Token preconfigurado ↗** (Cloudflare abre los 3 permisos ya marcados), copia el token y vuelve a la app: se pegará automáticamente para desplegar Worker + D1 en segundos *(o despliega manualmente siguiendo el [Manual de Cloudflare](docs/MANUAL_CLOUDFLARE.md))*.
3. Pulsa **Crear familia (Admin)** y genera una invitación QR.
4. En los demás teléfonos: abre **Conexión → Unirse a una familia** y escanea el QR generado por el Admin.

## Compilación desde el código fuente

- Stack: Kotlin puro sobre Android SDK nativo (`minSdk 24`, `compileSdk 36`, JDK 17, Gradle 8.10.2). Única dependencia: `com.google.zxing:core:3.5.3`.
- Compilación local: `gradle :app:assembleDebug` (salida en `app/build/outputs/apk/debug/app-debug.apk`).

## Licencia

Este proyecto se distribuye bajo la **[Licencia Pública General de GNU v3.0 (GPL-3.0)](LICENSE)** — consulta el archivo [`LICENSE`](LICENSE) para más detalles.

---

Made with ❤️ in Venezuela 🇻🇪 by [@apostolwario](https://github.com/ApostolWario)
