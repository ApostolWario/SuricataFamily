# Suricata Family

Aplicación Android privada y ligera (~1,7 MB) para compartir la ubicación en vivo entre los miembros de tu familia en un mapa interactivo, con **cifrado de extremo a extremo (AES-256-GCM)** sobre tu propio servidor gratuito en **Cloudflare Workers + D1**.

Sin VPN, sin cuentas de terceros, sin librerías nativas y sin suscripciones.

## Funcionalidades principales

- **Mapa familiar en vivo**: mapa OpenStreetMap a pantalla completa con pines circulares, chips rápidos por miembro, modo **En vivo / Pausado** y apertura directa en apps de mapas.
- **Avatares personalizables (E2EE)**: iniciales personalizadas, cualquier emoji o foto de la galería con colores libres de fondo y borde (paleta, deslizadores RGB y `#Hex`), sincronizados cifrados con la familia y personalizables también por miembro.
- **Cifrado de conocimiento cero**: nombres, avatares y coordenadas se cifran exclusivamente en el teléfono (`AES-256-GCM`, claves protegidas en `AndroidKeyStore`). El servidor nunca recibe la clave familiar.
- **Invitaciones de un solo uso**: roles automáticos (**Admin** / **Cliente**), códigos QR y enlaces `suricata://join` (o tokens `SURICATA1-…`) válidos durante 15 minutos y para un único uso.
- **Segundo plano, widget y respaldo**: publicación periódica en segundo plano, widget de escritorio **Miembros en línea**, estado del servidor en vivo en **Ajustes** y copias de seguridad cifradas `.suricatabak`.

## Documentación

- **[Manual de despliegue en Cloudflare Workers + D1](docs/MANUAL_CLOUDFLARE.md)**: guía paso a paso (desde el navegador sin terminal o con Wrangler CLI) para crear la base D1, aplicar `worker/schema.sql`, desplegar `worker/src/index.js`, configurar el binding `DB` y conectar la app.
- **[Documentación técnica y arquitectura](docs/ARQUITECTURA.md)**: modelo criptográfico E2EE, esquemas JSON cifrados, contrato completo de la API REST, esquema de D1 y SQLite local, sincronización en segundo plano y compilación Android.

## Inicio rápido

1. Descarga e instala el APK desde [GitHub Releases](https://github.com/ApostolWario/SuricataFamily/releases/latest) (Android 7.0+).
2. En el primer teléfono: abre **Conexión** → pulsa **Asistente automático Cloudflare (API Token)** para crear tu base D1 y desplegar el Worker automáticamente en segundos *(o despliega manualmente siguiendo el [Manual de Cloudflare](docs/MANUAL_CLOUDFLARE.md))*.
3. Pulsa **Crear familia (Admin)** y genera una invitación QR.
4. En los demás teléfonos: abre **Conexión → Unirse a una familia** y escanea el QR generado por el Admin.

## Compilación desde el código fuente

- Stack: Kotlin puro sobre Android SDK nativo (`minSdk 24`, `compileSdk 36`, JDK 17, Gradle 8.10.2). Única dependencia: `com.google.zxing:core:3.5.3`.
- Compilación local: `gradle :app:assembleDebug` (salida en `app/build/outputs/apk/debug/app-debug.apk`).

---

Made with ❤️ in Venezuela 🇻🇪 by [@apostolwario](https://github.com/ApostolWario)
