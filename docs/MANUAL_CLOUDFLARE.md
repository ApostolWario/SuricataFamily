# Manual de despliegue en Cloudflare Workers + D1

Esta guía explica paso a paso cómo crear tu propio servidor privado de **Suricata Family** en **Cloudflare Workers + D1** y conectarlo con la aplicación Android.

> **Coste y privacidad**
> - Todo funciona dentro de la **capa gratuita de Cloudflare** (hasta 100.000 peticiones/día en Workers y 5 GB de almacenamiento en D1, sin necesidad de tarjeta).
> - El servidor es de **conocimiento cero**: únicamente guarda bloques opacos cifrados con `AES-256-GCM`, tokens hasheados con `SHA-256` e invitaciones de un solo uso. Ni Cloudflare ni el Worker conocen jamás tu clave familiar, nombres, avatares ni coordenadas.

---

## Archivos necesarios del repositorio

- [`worker/schema.sql`](../worker/schema.sql): esquema de las 3 tablas SQLite (`families`, `members`, `invites`).
- [`worker/src/index.js`](../worker/src/index.js): código completo del Worker (sin dependencias externas).
- [`worker/wrangler.toml`](../worker/wrangler.toml): plantilla de configuración para despliegue por terminal con Wrangler.

Puedes desplegar usando **el asistente automático integrado en la app (Método 0, el más rápido)**, **solo el navegador (Método 1)** o **por terminal con Wrangler (Método 2)**.

---

## Método 0: Asistente automático desde la propia app (API Token)

La aplicación incluye un asistente automático en **Conexión → Asistente automático Cloudflare (API Token)** que crea la base D1, aplica `schema.sql`, registra el subdominio `workers.dev`, despliega el Worker con el binding `DB` y comprueba `/api/health` sin tocar un PC ni copiar código.

1. Abre la app → pestaña **Conexión** → pulsa **Asistente automático Cloudflare (API Token)**.
2. Pulsa **Crear API Token en Cloudflare ↗** (abre `dash.cloudflare.com/profile/api-tokens`) → **Create Token** → **Create Custom Token** con estos permisos:
   - `Account` · `Workers Scripts` · **Edit**
   - `Account` · `D1` · **Edit** *(o Write)*
   - `Account` · `Account Settings` · **Read** *(opcional si pegas tu Account ID en «Opciones avanzadas»)*
3. Copia el token generado, pégalo en el asistente y pulsa **Desplegar Worker y D1 automáticamente**.
4. Cuando los 6 pasos aparezcan en verde, pulsa **Crear familia (Admin)** (el token se borra de la pantalla y nunca se guarda en el teléfono; además puedes revocar el token en Cloudflare en cuanto termine el despliegue).

---

## Método 1: Despliegue desde el navegador (sin terminal)

No necesitas instalar Node.js ni ninguna herramienta en tu equipo.

### Paso 1 — Crear o abrir tu cuenta de Cloudflare

1. Entra en [dash.cloudflare.com](https://dash.cloudflare.com/) e inicia sesión (o crea una cuenta gratuita).
2. En el menú lateral izquierdo, asegúrate de ver la sección **Storage & Databases** y **Compute (Workers)**.

### Paso 2 — Crear la base de datos D1

1. En el menú lateral, ve a **Storage & Databases → D1 SQL Database**.
2. Pulsa **Create** (o **Create database**).
3. Escribe el nombre:
   ```text
   suricata-family-db
   ```
4. Deja la ubicación en automático (o la región más cercana a tu familia) y pulsa **Create**.

### Paso 3 — Crear las tablas en D1 (`schema.sql`)

1. Dentro de la base de datos `suricata-family-db`, abre la pestaña **Console**.
2. Abre el archivo [`worker/schema.sql`](../worker/schema.sql) de este repositorio, copia todo su contenido y pégalo en el cuadro SQL de la consola:

```sql
CREATE TABLE IF NOT EXISTS families (
  id TEXT PRIMARY KEY,
  admin_device_id TEXT NOT NULL,
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS members (
  family_id TEXT NOT NULL,
  device_id TEXT NOT NULL,
  role TEXT NOT NULL CHECK (role IN ('ADMIN', 'CLIENT')),
  token_hash TEXT NOT NULL,
  enc_profile TEXT NOT NULL DEFAULT '',
  enc_location TEXT NOT NULL DEFAULT '',
  last_seen INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (family_id, device_id),
  FOREIGN KEY (family_id) REFERENCES families(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_members_family ON members(family_id);
CREATE INDEX IF NOT EXISTS idx_members_token ON members(family_id, token_hash);

CREATE TABLE IF NOT EXISTS invites (
  id TEXT PRIMARY KEY,
  family_id TEXT NOT NULL,
  code_hash TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  used INTEGER NOT NULL DEFAULT 0,
  attempts INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  FOREIGN KEY (family_id) REFERENCES families(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_invites_family ON invites(family_id, used, expires_at);
```

3. Pulsa **Execute**.
4. Verifica en la pestaña **Tables** que aparezcan las 3 tablas: `families`, `members` e `invites`.

### Paso 4 — Crear el Worker y subir `index.js`

1. En el menú lateral de Cloudflare, ve a **Compute (Workers) → Workers & Pages**.
2. Pulsa **Create** → **Start with Hello World!** (o **Create Worker**).
3. Asigna el nombre:
   ```text
   suricata-family-worker
   ```
   *(Si es la primera vez que usas Workers, Cloudflare te pedirá elegir un subdominio gratuito `*.workers.dev`, por ejemplo `mi-familia.workers.dev`.)*
4. Pulsa **Deploy** para crear el esqueleto inicial.
5. En la página del Worker recién creado, pulsa **Edit code**.
6. Borra el código de ejemplo que viene en `worker.js` / `index.js`, copia **todo** el contenido de [`worker/src/index.js`](../worker/src/index.js) y pégalo ahí.
7. Pulsa **Deploy** (arriba a la derecha) y vuelve atrás a la ficha del Worker.

### Paso 5 — Vincular la base D1 al Worker (Binding `DB`)

> **Paso imprescindible**: sin este enlace el Worker responderá con error `500 DB_NOT_BOUND`.

1. Dentro de `suricata-family-worker`, abre **Settings → Bindings** (o **Variables and Secrets → Bindings**).
2. Pulsa **Add** → elige **D1 database**.
3. Rellena exactamente:
   - **Variable name**: `DB` *(en mayúsculas, exactamente `DB`)*
   - **D1 database**: `suricata-family-db`
4. Pulsa **Save** / **Deploy**.

### Paso 6 — Comprobar que el servidor responde (`/api/health`)

1. Copia la URL pública de tu Worker (la verás en la parte superior del panel, con forma `https://suricata-family-worker.<tu-subdominio>.workers.dev`).
2. Ábrela en el navegador añadiendo `/api/health`:
   ```text
   https://suricata-family-worker.<tu-subdominio>.workers.dev/api/health
   ```
3. Debe devolver un JSON similar a:
   ```json
   {
     "ok": true,
     "service": "suricata-family-worker",
     "version": "1.0.0",
     "serverTime": 1765000000000
   }
   ```

---

## Método 2: Despliegue desde terminal con Wrangler CLI

Requisitos: **Node.js 18+** y `npx`.

### 1. Iniciar sesión en Cloudflare

```bash
cd worker
npx wrangler login
```

Se abrirá el navegador para autorizar Wrangler con tu cuenta de Cloudflare.

### 2. Crear la base de datos D1

```bash
npx wrangler d1 create suricata-family-db
```

Wrangler imprimirá un bloque con el `database_id` (un UUID). Copia ese valor en [`worker/wrangler.toml`](../worker/wrangler.toml):

```toml
[[d1_databases]]
binding = "DB"
database_name = "suricata-family-db"
database_id = "PEGA_AQUI_TU_UUID"
```

> **Buena práctica**: si trabajas en un repositorio público, evita subir tu `database_id` personal a Git.

### 3. Aplicar el esquema SQL en la base remota

```bash
npx wrangler d1 execute suricata-family-db --remote --file=schema.sql
```

Puedes verificar que las tablas existen con:

```bash
npx wrangler d1 execute suricata-family-db --remote --command="SELECT name FROM sqlite_master WHERE type='table';"
```

### 4. Desplegar el Worker

```bash
npx wrangler deploy
```

Wrangler imprimirá la URL final (`https://suricata-family-worker.<tu-subdominio>.workers.dev`). Compruébala con:

```bash
curl -s https://suricata-family-worker.<tu-subdominio>.workers.dev/api/health
```

---

## Conectar la app Suricata Family al servidor

### 1. Primer teléfono (Admin)

1. Instala el APK de **Suricata Family** y abre la pestaña **Conexión**.
2. En **Servidor de la familia (HTTPS)** pega la URL de tu Worker (sin `/api/health` al final), por ejemplo:
   ```text
   https://suricata-family-worker.mi-subdominio.workers.dev
   ```
3. Pulsa **Probar**. Si todo está bien verás `Servidor Cloudflare en línea ✓`.
4. Escribe tu nombre en el campo **Tu nombre en el mapa**, pulsa **Guardar** y, si quieres, toca el avatar o **Avatar** para personalizarlo.
5. Pulsa **Crear familia (Admin)**.
   - El teléfono genera localmente una clave `AES-256` aleatoria (guardada en **Android Keystore**) y registra la familia en tu Worker.
   - A partir de ahora aparece el botón **Invitar miembro (QR / enlace · 15 min)**.

### 2. Resto de teléfonos (Clientes)

1. En el teléfono del **Admin**, pulsa **Invitar miembro (QR / enlace · 15 min)**.
   - Se genera un código numérico de 6 dígitos de **un solo uso** (caduca en 15 minutos) junto con un **código QR** y un enlace `suricata://join?...` (también compartible como token compacto `SURICATA1-...`).
   - La clave de cifrado familiar viaja **solo dentro de ese QR/enlace**; el servidor nunca la recibe.
2. En el teléfono del nuevo miembro, abre **Conexión → Unirse a una familia**:
   - Pulsa **Escanear QR** y apunta a la pantalla del Admin, o
   - Pulsa **Pegar enlace** si lo enviaste por mensajería privada.
3. No hace falta escribir la URL del Worker en los Clientes: ya viaja incluida dentro del QR/enlace.
4. En **Ajustes**, concede permiso de ubicación (y «Permitir siempre» + sin optimización de batería si deseas actualización en segundo plano) y verifica la tarjeta de **Estado del servidor** pulsando **Comprobar**.

---

## Solución de problemas frecuentes

| Síntoma | Causa habitual | Solución |
|---|---|---|
| `HTTP 500` con `DB_NOT_BOUND` | Falta el binding `DB` en el Worker. | En Cloudflare: **Worker → Settings → Bindings → Add → D1 database** con nombre exacto `DB` apuntando a `suricata-family-db`, y vuelve a guardar/desplegar. |
| Error SSL (`handshake failure`) justo al crear el subdominio | Cloudflare tarda 1–2 minutos en emitir el certificado TLS para un subdominio `*.workers.dev` recién estrenado. | Espera 1–2 minutos y vuelve a abrir `/api/health` o pulsar **Probar**. |
| `403 INVALID_INVITE` al unirse | El código de 6 dígitos expiró (15 min), ya fue usado por otro dispositivo o superó los 5 intentos fallidos. | Genera una nueva invitación desde el teléfono del **Admin**. |
| `401 REVOKED` y la app vuelve a «Sin configurar» | El Admin expulsó al dispositivo o la familia se eliminó en D1. | Pide una nueva invitación al Admin y vuelve a unirte. |
| Miembros aparecen «offline» aunque envían ubicación | Desfase grande entre el reloj del teléfono y la hora real. | Revisa la tarjeta **Estado del servidor** en **Ajustes** (muestra el desfase en segundos) y activa fecha/hora automática en Android. |
| La app no acepta `http://` | La app prohíbe tráfico en claro (`usesCleartextTraffic="false"`). | Usa siempre `https://` (Cloudflare Workers sirve HTTPS por defecto). |

### Cómo vaciar por completo la base de datos D1 (reinicio limpio)

Si hiciste pruebas y quieres dejar D1 vacía sin borrar las tablas, ejecuta en **D1 → Console** (o con `wrangler d1 execute`):

```sql
DELETE FROM invites;
DELETE FROM members;
DELETE FROM families;
```
