# Documentación técnica — Suricata Family

Este documento describe la arquitectura, el modelo criptográfico E2EE, el contrato de API HTTPS, el esquema de datos y la estructura del cliente Android de **Suricata Family**.

---

## 1. Visión general y stack

| Capa | Tecnología | Detalles |
|---|---|---|
| **App Android** | Kotlin + Android SDK nativo | `applicationId = suricata.family.app`, `minSdk = 24`, `compileSdk = 36`, `Java 17`. Sin AndroidX, sin Compose, sin librerías nativas `.so` (~1,7 MB). |
| **Única dependencia externa** | `com.google.zxing:core:3.5.3` | Generación y lectura de códigos QR de invitación. |
| **Mapa** | `WebView` + teselas OpenStreetMap | Motor ligero en HTML/JS embebido ([`ActividadMapaCliente.kt`](../app/src/main/java/suricata/family/app/red/ActividadMapaCliente.kt)) con puente `JavascriptInterface` (`AndroidMapa`). |
| **Backend** | Cloudflare Workers + D1 (SQLite) | [`worker/src/index.js`](../worker/src/index.js) sin dependencias externas + [`worker/schema.sql`](../worker/schema.sql). |
| **Cifrado** | `AES-256-GCM` + `AndroidKeyStore` | Cifrado extremo a extremo de perfiles, avatares y coordenadas en el dispositivo (`CriptoWan.kt`). |
| **Red** | `HttpURLConnection` solo HTTPS | `android:usesCleartextTraffic="false"` en `AndroidManifest.xml`. |

---

## 2. Estructura del proyecto

```text
.
├── app/
│   ├── build.gradle.kts                      # Configuración Gradle, firma opcional por keystore.properties y ZXing
│   └── src/main/
│       ├── AndroidManifest.xml               # Permisos GPS/cámara/FGS, deep link suricata://join, usesCleartextTraffic=false
│       ├── java/suricata/family/app/
│       │   ├── ActividadPrincipal.kt         # 3 pestañas: Mapa, Conexión y Ajustes
│       │   ├── AplicacionSuricata.kt         # Arranque inicial y reactivación del servicio en segundo plano
│       │   ├── AvisosUi.kt                   # Broadcast local para sincronizar pantallas y widget
│       │   ├── datos/
│       │   │   ├── AvatarMiembro.kt          # Modelo, compresión JPEG <= 2,4 KB y render circular de avatares
│       │   │   ├── BaseDatosSync.kt          # SQLite local (suricata.db, VERSION_BD = 9)
│       │   │   ├── DialogoEditorAvatar.kt    # Editor interactivo (Iniciales, Emoji, Foto, RGB + Hex)
│       │   │   ├── Modelos.kt                # RolFamiliar, RolRemoto, DispositivoConfianza, MiembroFamiliaUbicacion
│       │   │   └── PreferenciasSeguras.kt    # SharedPreferences con cifrado Keystore para token y clave E2EE
│       │   ├── red/
│       │   │   ├── ActividadDetalleCliente.kt # Ficha de miembro, estado, mapa individual, avatar local y expulsión
│       │   │   ├── ActividadEscanerQr.kt     # Escáner de cámara nativo con ZXing
│       │   │   ├── ActividadMapaCliente.kt   # Mapa dedicado + motor HTML_MAPA_OSM compartido
│       │   │   ├── ClienteNubeSuricata.kt    # Cliente HTTPS E2EE, caché y sonda /api/health
│       │   │   ├── ComprobadorActualizaciones.kt # Consulta GitHub Releases
│       │   │   ├── ControladorMapaFamiliar.kt # Mapa embebido en la pestaña Mapa (ciclo 15 s)
│       │   │   ├── CriptoWan.kt              # AES-256-GCM, SHA-256/HMAC, PBKDF2 y generación segura
│       │   │   ├── DesplegadorCloudflare.kt  # Cliente REST v4 de Cloudflare (D1 + SQL + Worker + binding DB)
│       │   │   ├── DialogoWizardCloudflare.kt # Asistente visual paso a paso con API Token temporal
│       │   │   ├── ProveedorQrServidor.kt    # FileProvider temporal para compartir imagen QR
│       │   │   ├── QrVinculacion.kt          # Formato suricata://join y token compacto SURICATA1-...
│       │   │   └── UbicacionLocal.kt         # Lectura GPS/Red mediante LocationManager nativo
│       │   ├── seguridad/
│       │   │   ├── GestorPermisosAlmacenamiento.kt
│       │   │   ├── GestorRespaldoServidor.kt # Exportación/restauración .suricatabak (PBKDF2 + AES-256-GCM)
│       │   │   └── GestorVisibilidad.kt      # Detección de widgets colocados
│       │   ├── sincronizacion/
│       │   │   ├── GestorInicioAutomatico.kt # Coordinación de arranque, JobScheduler y recuperación
│       │   │   ├── ProgramadorSync.kt        # Receptor BOOT_COMPLETED / MY_PACKAGE_REPLACED
│       │   │   └── ServicioInicioCliente.kt  # Foreground Service (subida periódica cada 60 s)
│       │   └── widget/
│       │       └── WidgetServidorHosts.kt    # Widget de escritorio «Miembros en línea»
│       └── assets/worker/                    # Copia embebida de index.js y schema.sql para el asistente Cloudflare
│       └── res/                              # Layouts, tema oscuro (#111022 / #8344F2 / #5CE6A0), drawables e iconos
├── docs/
│   ├── ARQUITECTURA.md                       # Este documento
│   └── MANUAL_CLOUDFLARE.md                  # Manual paso a paso para Workers + D1
├── worker/
│   ├── schema.sql                            # Esquema SQLite para D1
│   ├── wrangler.toml                         # Plantilla Wrangler (sin IDs personales)
│   └── src/index.js                          # Worker HTTPS sin dependencias
├── build.gradle.kts
├── gradle.properties
├── settings.gradle.kts
└── README.md
```

---

## 3. Modelo de seguridad y cifrado (Zero-Knowledge E2EE)

### 3.1 Clave familiar (`claveFamiliaBase64`)
- Al pulsar **Crear familia (Admin)**, el teléfono genera 32 bytes criptográficamente aleatorios (`SecureRandom`, 256 bits) mediante `CriptoWan.generarClaveCompartidaBase64()`.
- Esta clave **nunca** se envía al Worker ni se guarda en D1.
- En cada dispositivo se almacena cifrada en `SharedPreferences` (`suricata_prefs_seguras`) utilizando una clave maestra AES-GCM en **Android Keystore** (`alias = suricata_aes_gcm_key`).
- Solo se transfiere a nuevos miembros de forma directa a través del código QR o enlace de invitación.

### 3.2 Formato de bloques cifrados (`CriptoWan.cifrarBloqueGcm`)
Todos los bloques `encProfile` y `encLocation` enviados al servidor siguen el mismo formato binario codificado en Base64 (`NO_WRAP`):

```text
Base64( [12 bytes IV aleatorio] || [ciphertext AES-256-GCM] || [16 bytes tag de autenticación GCM (128 bits)] )
```

### 3.3 Esquema JSON cifrado dentro de `encProfile`
```json
{
  "name": "Nombre del miembro",
  "avatar": {
    "t": "iniciales | emoji | foto",
    "tx": "texto o emoji opcional (máx. 8 chars)",
    "bg": "#8344F2",
    "bd": "#5CE6A0",
    "img": "Base64 JPEG <= 2400 bytes (solo si t == foto)"
  }
}
```
- Cuando `t == "foto"`, [`AvatarMiembro.comprimirFotoDesdeUri`](../app/src/main/java/suricata/family/app/datos/AvatarMiembro.kt) recorta la imagen a cuadrado centrado y reduce resolución/calidad progresivamente (`96 → 80 → 68 → 56 px`) hasta que el JPEG pese **≤ 2.400 bytes** (~3.200 caracteres Base64). El bloque `encProfile` resultante (~4.500 caracteres tras AES-256-GCM) queda siempre con margen amplio bajo el límite del Worker (`MAX_CIPHERTEXT_LEN = 8192`).
- Si un perfil antiguo no incluye el campo `"avatar"`, el cliente genera automáticamente un avatar determinista con iniciales.

### 3.4 Esquema JSON cifrado dentro de `encLocation`
```json
{
  "lat": 10.480594,
  "lon": -66.903606,
  "acc": 12.5,
  "alt": 910.0,
  "prov": "gps",
  "ts": 1765000000000
}
```
*(Si un miembro aún no tiene lectura GPS al actualizar solo su perfil, envía `{"empty": true}` cifrado.)*

### 3.5 Autenticación y revocación de dispositivos
- Al crear familia o unirse, el Worker emite un `deviceToken` aleatorio de 32 bytes (64 hex).
- El Worker **solo guarda `SHA-256(deviceToken)`** en `members.token_hash`.
- Todas las peticiones autenticadas envían `Authorization: Bearer <deviceToken>`.
- Cuando el Admin revoca a un miembro (`DELETE /api/families/:id/members/:deviceId`), su fila se borra en D1; en su siguiente petición el Worker responde `401 {"error":"REVOKED"}` y `ClienteNubeSuricata.manejarRevocacionLocal()` limpia credenciales locales, caché y devuelve el dispositivo a `RolFamiliar.SIN_CONFIGURAR`.

### 3.6 Formato de invitación (QR, URI y token compacto)
- **URI estándar** (deep link registrado en `AndroidManifest.xml`):
  ```text
  suricata://join?u=<url_worker_https>&f=<id_familia>&i=<codigo_6_digitos>&k=<clave_e2ee_b64url>[&n=<nombre>]
  ```
- **Token compacto** (para mensajería sin romper enlaces):
  ```text
  SURICATA1-<Base64UrlSafeNoPad(URI completa)>
  ```
- Cada invitación expira a los **15 minutos**, admite un máximo de **5 intentos** fallidos y se consume de forma atómica (`UPDATE invites SET used = 1 WHERE id = ? AND used = 0`).

### 3.7 Copias de seguridad cifradas (`.suricatabak`)
Implementadas en [`GestorRespaldoServidor.kt`](../app/src/main/java/suricata/family/app/seguridad/GestorRespaldoServidor.kt):
- **Formato**: `SURICATA_CLOUD_BACKUP` (versión `2`).
- **Derivación de clave**: `PBKDF2WithHmacSHA256`, **120.000 iteraciones**, sal aleatoria de 16 bytes, clave de 256 bits.
- **Cifrado del payload**: `AES-256-GCM` con IV de 12 bytes.
- **Contenido respaldado**: `idDispositivoLocal`, `nombreDispositivoLocal`, `avatarLocalJson`, `servidorNubeUrl`, `idFamilia`, `tokenDispositivoNube`, `claveFamiliaBase64` y `rolFamiliar`.

---

## 4. Contrato de API HTTPS del Worker

Base: `https://<tu-worker>.workers.dev` — Todas las respuestas son JSON con `Cache-Control: no-store`. Límites: `MAX_BODY_BYTES = 16 KB`, `MAX_CIPHERTEXT_LEN = 8192`.

| Método y ruta | Auth | Descripción | Respuesta OK |
|---|---|---|---|
| `GET /` o `GET /api/health` | No | Comprobación de salud, versión y reloj del servidor (usada por **Probar** y **Estado del servidor** en Ajustes). | `200`: `{ ok, service, version, serverTime }` |
| `POST /api/families` | No | Crea una familia nueva y registra al emisor como `ADMIN`. Body: `{ deviceId, encProfile }`. | `201`: `{ ok, familyId, deviceId, role: "ADMIN", deviceToken, serverTime }` |
| `POST /api/families/:id/invites` | Bearer (`ADMIN`) | Genera una invitación temporal de 6 dígitos (1 uso, 15 min). | `201`: `{ ok, familyId, code, expiresAt, serverTime }` |
| `POST /api/families/:id/join` | No | Valida el código de 6 dígitos (consumo atómico) y registra al dispositivo como `CLIENT`. Body: `{ inviteCode, deviceId, encProfile }`. | `200`: `{ ok, familyId, deviceId, role: "CLIENT", deviceToken, serverTime }` |
| `PUT /api/families/:id/location` | Bearer | Actualiza `enc_location` (y opcionalmente `enc_profile`) y refresca `last_seen`. Body: `{ encLocation, encProfile? }`. | `200`: `{ ok, serverTime }` |
| `GET /api/families/:id/locations` | Bearer | Devuelve todos los miembros cifrados de la familia y su estado `online` (`now - last_seen <= 180_000 ms`). | `200`: `{ ok, familyId, role, serverTime, members: [...] }` |
| `DELETE /api/families/:id/members/:deviceId` | Bearer | El `ADMIN` puede expulsar a cualquier `CLIENT` (o eliminar toda la familia si se borra a sí mismo); un `CLIENT` solo puede eliminarse a sí mismo. | `200`: `{ ok, deleted, serverTime }` |

**Códigos de error principales**:
- `400`: `INVALID_JSON`, `INVALID_DEVICE_ID`, `INVALID_CIPHERTEXT`, `INVALID_INVITE`
- `401`: `REVOKED` (token ausente, inválido o miembro expulsado → la app limpia la sesión local)
- `403`: `FORBIDDEN` (acción exclusiva de Admin) o `INVALID_INVITE` (código caducado, usado o incorrecto)
- `404`: `NOT_FOUND`, `FAMILY_NOT_FOUND`, `MEMBER_NOT_FOUND`
- `413`: `PAYLOAD_TOO_LARGE`
- `500`: `DB_NOT_BOUND` (falta configurar el binding `DB` en Cloudflare)

---

## 5. Bases de datos

### 5.1 Cloudflare D1 (`worker/schema.sql`)
- **`families`**: `id` (PK), `admin_device_id`, `created_at`.
- **`members`**: `(family_id, device_id)` (PK), `role` (`ADMIN`/`CLIENT`), `token_hash`, `enc_profile`, `enc_location`, `last_seen`, `created_at`.
- **`invites`**: `id` (PK), `family_id`, `code_hash` (`SHA-256("${familyId}:${code}")`), `expires_at`, `used`, `attempts`, `created_at`.

### 5.2 SQLite local en Android (`BaseDatosSync.kt`, `suricata.db`, `VERSION_BD = 9`)
- **`miembros_familia`**: caché descifrada de miembros remotos (`id_dispositivo`, `nombre`, `rol_remoto`, `activo`, `fecha_vinculacion`, `ultima_conexion`, `en_linea`, `avatar_json`, `avatar_local_json`).
  - `avatar_json` almacena el avatar sincronizado E2EE elegido por el propio miembro.
  - `avatar_local_json` almacena un avatar personalizado localmente por el usuario para ese miembro (tiene prioridad visual y no se sobrescribe al sincronizar desde el Worker).
- **`historial_eventos`**: registro interno rotativo (retención máxima 7 días / 2.000 filas).

---

## 6. Sincronización, mapa y diagnóstico de red

- **Mapa en primer plano (`ControladorMapaFamiliar.kt`)**: mientras la pestaña **Mapa** está visible y en modo **En vivo**, publica la ubicación local cifrada (si está habilitada) y descarga las ubicaciones de la familia cada **15 segundos**.
- **Segundo plano (`ServicioInicioCliente.kt`)**: servicio en primer plano (`START_STICKY`, `foregroundServiceType="location|specialUse"`) con `ScheduledExecutorService` que publica y sincroniza cada **60 segundos**, observador `ConnectivityManager.NetworkCallback` para resincronizar al recuperar cobertura y `JobService` de vigilancia periódica.
- **Ventana «En línea»**: el Worker marca `online = true` si `last_seen` tiene menos de **180 segundos** (3 minutos). Como cada teléfono sube directamente al Worker, los miembros siguen viéndose incluso si el teléfono del Admin está apagado.
- **Sonda de estado del servidor (`ClienteNubeSuricata.sensarServidor`)**: mide el RTT real a `/api/health`, extrae `version` y calcula el desfase de reloj (`serverTime - relojLocal`). Si el Worker no responde, consulta `https://www.cloudflare.com/cdn-cgi/trace` para distinguir si el teléfono no tiene internet o si el Worker está caído.

---

## 7. Compilación y firma local de la app Android

Requisitos: **JDK 17**, **Android SDK (API 36)** y **Gradle 8.10.2**.

```bash
gradle :app:assembleDebug
```

El APK se genera en `app/build/outputs/apk/debug/app-debug.apk`.

### Firma con certificado propio (opcional)
[`app/build.gradle.kts`](../app/build.gradle.kts) detecta automáticamente un archivo `keystore.properties` en la raíz (ignorado por `.gitignore`) con:

```properties
storeFile=mi-certificado.jks
storePassword=tu_password
keyAlias=tu_alias
keyPassword=tu_password_clave
```

Si `keystore.properties` existe, tanto `release` como `debug` se firman con ese certificado (v1+v2+v3). Si no existe, Gradle utiliza la firma de depuración local.
