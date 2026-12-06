/**
 * Suricata Family — Cloudflare Worker + D1 (Zero-Knowledge E2EE)
 *
 * Sin dependencias externas ni imports: puedes desplegarlo con Wrangler o
 * copiar y pegar este archivo directamente en el panel web de Cloudflare.
 *
 * El servidor gestiona únicamente familias, invitaciones de un solo uso (15 min),
 * tokens de dispositivo hasheados con SHA-256 y paquetes opacos cifrados AES-256-GCM.
 * Nunca conoce la clave familiar ni ve nombres, avatares o coordenadas en claro.
 */

const INVITE_TTL_MS = 15 * 60 * 1000;
const MAX_INVITE_ATTEMPTS = 5;
const ONLINE_WINDOW_MS = 180 * 1000;
const MAX_BODY_BYTES = 16 * 1024;
const MAX_CIPHERTEXT_LEN = 8192;
const MESSAGE_RETENTION_MS = 30 * 24 * 60 * 60 * 1000;
const MAX_MESSAGES_PER_FAMILY = 500;
let messagesTableReady = false;

export default {
  async fetch(request, env) {
    try {
      if (request.method === "OPTIONS") {
        return jsonResponse({ ok: true }, 204);
      }

      const url = new URL(request.url);
      const path = url.pathname.replace(/\/+$/, "") || "/";
      const method = request.method.toUpperCase();

      if (method === "GET" && (path === "/" || path === "/api/health")) {
        return jsonResponse({
          ok: true,
          service: "suricata-family-worker",
          version: "1.1.0",
          serverTime: Date.now(),
        });
      }

      if (!env.DB) {
        return errorResponse(500, "DB_NOT_BOUND", "Falta vincular la base de datos D1 (binding DB).");
      }

      // POST /api/families -> Crear familia (el creador queda como ADMIN)
      if (method === "POST" && path === "/api/families") {
        return await handleCreateFamily(request, env);
      }

      // Rutas bajo /api/families/:familyId/...
      const famMatch = path.match(/^\/api\/families\/([a-zA-Z0-9_-]{8,64})(\/.*)?$/);
      if (famMatch) {
        const familyId = famMatch[1];
        const subPath = famMatch[2] || "";

        if (method === "POST" && subPath === "/invites") {
          return await handleCreateInvite(request, env, familyId);
        }
        if (method === "POST" && subPath === "/join") {
          return await handleJoinFamily(request, env, familyId);
        }
        if (method === "PUT" && subPath === "/location") {
          return await handleUpdateLocation(request, env, familyId);
        }
        if (method === "GET" && subPath === "/locations") {
          return await handleGetLocations(request, env, familyId);
        }
        if (method === "POST" && subPath === "/messages") {
          return await handlePostMessage(request, env, familyId);
        }
        if (method === "GET" && subPath === "/messages") {
          return await handleGetMessages(request, env, familyId, url);
        }
        const delMemberMatch = subPath.match(/^\/members\/([a-zA-Z0-9_-]{4,64})$/);
        if (method === "DELETE" && delMemberMatch) {
          return await handleDeleteMember(request, env, familyId, delMemberMatch[1]);
        }
      }

      return errorResponse(404, "NOT_FOUND", "Ruta no encontrada.");
    } catch (err) {
      if (err && err.status) {
        return errorResponse(err.status, err.code || "ERROR", err.message || "Error en la solicitud.");
      }
      return errorResponse(500, "INTERNAL_ERROR", "Error interno del servidor.");
    }
  },
};

async function handleCreateFamily(request, env) {
  const body = await readJsonBody(request);
  const deviceId = validateDeviceId(body.deviceId);
  const encProfile = validateCiphertext(body.encProfile, true);

  const now = Date.now();
  const familyId = randomHex(12);
  const deviceToken = randomHex(32);
  const tokenHash = await sha256Hex(deviceToken);

  await env.DB.prepare(
    "INSERT INTO families (id, admin_device_id, created_at) VALUES (?, ?, ?)"
  ).bind(familyId, deviceId, now).run();

  await env.DB.prepare(
    `INSERT INTO members (family_id, device_id, role, token_hash, enc_profile, enc_location, last_seen, created_at)
     VALUES (?, ?, 'ADMIN', ?, ?, '', ?, ?)`
  ).bind(familyId, deviceId, tokenHash, encProfile, now, now).run();

  return jsonResponse({
    ok: true,
    familyId,
    deviceId,
    role: "ADMIN",
    deviceToken,
    serverTime: now,
  }, 201);
}

async function handleCreateInvite(request, env, familyId) {
  const caller = await authenticateMember(request, env, familyId);
  if (caller.role !== "ADMIN") {
    return errorResponse(403, "FORBIDDEN", "Solo el Admin puede crear invitaciones.");
  }

  const now = Date.now();
  const expiresAt = now + INVITE_TTL_MS;
  const code = randomDigits(6);
  const codeHash = await sha256Hex(`${familyId}:${code}`);
  const inviteId = randomHex(12);

  await env.DB.prepare(
    "DELETE FROM invites WHERE family_id = ? AND (used = 1 OR expires_at <= ?)"
  ).bind(familyId, now).run();

  await env.DB.prepare(
    `INSERT INTO invites (id, family_id, code_hash, expires_at, used, attempts, created_at)
     VALUES (?, ?, ?, ?, 0, 0, ?)`
  ).bind(inviteId, familyId, codeHash, expiresAt, now).run();

  return jsonResponse({
    ok: true,
    familyId,
    code,
    expiresAt,
    serverTime: now,
  }, 201);
}

async function handleJoinFamily(request, env, familyId) {
  const body = await readJsonBody(request);
  const deviceId = validateDeviceId(body.deviceId);
  const encProfile = validateCiphertext(body.encProfile, true);
  const inviteCode = String(body.inviteCode || "").replace(/\D/g, "");
  if (inviteCode.length !== 6) {
    return errorResponse(400, "INVALID_INVITE", "El código de invitación debe tener 6 dígitos.");
  }

  const family = await env.DB.prepare(
    "SELECT id FROM families WHERE id = ?"
  ).bind(familyId).first();
  if (!family) {
    return errorResponse(404, "FAMILY_NOT_FOUND", "La familia no existe.");
  }

  const now = Date.now();
  const codeHash = await sha256Hex(`${familyId}:${inviteCode}`);

  const invite = await env.DB.prepare(
    `SELECT id, code_hash, expires_at, used, attempts
     FROM invites
     WHERE family_id = ? AND used = 0 AND expires_at > ?
     ORDER BY created_at DESC
     LIMIT 1`
  ).bind(familyId, now).first();

  if (!invite) {
    return errorResponse(403, "INVALID_INVITE", "No hay ninguna invitación activa o ya expiró.");
  }

  if (invite.attempts >= MAX_INVITE_ATTEMPTS) {
    await env.DB.prepare("UPDATE invites SET used = 1 WHERE id = ?").bind(invite.id).run();
    return errorResponse(403, "INVALID_INVITE", "La invitación superó el máximo de intentos.");
  }

  if (!timingSafeEqualHex(invite.code_hash, codeHash)) {
    const nextAttempts = Number(invite.attempts || 0) + 1;
    await env.DB.prepare(
      "UPDATE invites SET attempts = ?, used = CASE WHEN ? >= ? THEN 1 ELSE used END WHERE id = ?"
    ).bind(nextAttempts, nextAttempts, MAX_INVITE_ATTEMPTS, invite.id).run();
    return errorResponse(403, "INVALID_INVITE", "Código de invitación incorrecto.");
  }

  // Consumo atómico de 1 solo uso
  const consume = await env.DB.prepare(
    "UPDATE invites SET used = 1 WHERE id = ? AND used = 0"
  ).bind(invite.id).run();
  const changed = consume && consume.meta ? Number(consume.meta.changes || 0) : 0;
  if (changed !== 1) {
    return errorResponse(403, "INVALID_INVITE", "Esta invitación ya fue utilizada.");
  }

  const existing = await env.DB.prepare(
    "SELECT role FROM members WHERE family_id = ? AND device_id = ?"
  ).bind(familyId, deviceId).first();

  const role = existing && existing.role === "ADMIN" ? "ADMIN" : "CLIENT";
  const deviceToken = randomHex(32);
  const tokenHash = await sha256Hex(deviceToken);

  if (existing) {
    await env.DB.prepare(
      `UPDATE members
       SET token_hash = ?, enc_profile = ?, last_seen = ?
       WHERE family_id = ? AND device_id = ?`
    ).bind(tokenHash, encProfile, now, familyId, deviceId).run();
  } else {
    await env.DB.prepare(
      `INSERT INTO members (family_id, device_id, role, token_hash, enc_profile, enc_location, last_seen, created_at)
       VALUES (?, ?, ?, ?, ?, '', ?, ?)`
    ).bind(familyId, deviceId, role, tokenHash, encProfile, now, now).run();
  }

  return jsonResponse({
    ok: true,
    familyId,
    deviceId,
    role,
    deviceToken,
    serverTime: now,
  }, 200);
}

async function handleUpdateLocation(request, env, familyId) {
  const caller = await authenticateMember(request, env, familyId);
  const body = await readJsonBody(request);
  const encLocation = validateCiphertext(body.encLocation, true);
  const hasProfile = typeof body.encProfile === "string" && body.encProfile.trim().length > 0;
  const encProfile = hasProfile ? validateCiphertext(body.encProfile, true) : null;

  const now = Date.now();
  if (encProfile !== null) {
    await env.DB.prepare(
      `UPDATE members
       SET enc_location = ?, enc_profile = ?, last_seen = ?
       WHERE family_id = ? AND device_id = ?`
    ).bind(encLocation, encProfile, now, familyId, caller.device_id).run();
  } else {
    await env.DB.prepare(
      `UPDATE members
       SET enc_location = ?, last_seen = ?
       WHERE family_id = ? AND device_id = ?`
    ).bind(encLocation, now, familyId, caller.device_id).run();
  }

  return jsonResponse({
    ok: true,
    serverTime: now,
  });
}

async function handleGetLocations(request, env, familyId) {
  const caller = await authenticateMember(request, env, familyId);
  const now = Date.now();

  const rows = await env.DB.prepare(
    `SELECT device_id, role, enc_profile, enc_location, last_seen
     FROM members
     WHERE family_id = ?
     ORDER BY CASE WHEN role = 'ADMIN' THEN 0 ELSE 1 END, created_at ASC`
  ).bind(familyId).all();

  const members = (rows.results || []).map((r) => {
    const lastSeen = Number(r.last_seen || 0);
    return {
      deviceId: r.device_id,
      role: r.role,
      encProfile: r.enc_profile || "",
      encLocation: r.enc_location || "",
      lastSeen,
      online: lastSeen > 0 && (now - lastSeen) <= ONLINE_WINDOW_MS,
    };
  });

  return jsonResponse({
    ok: true,
    familyId,
    role: caller.role,
    serverTime: now,
    members,
  });
}

async function handleDeleteMember(request, env, familyId, targetDeviceId) {
  const caller = await authenticateMember(request, env, familyId);
  const isSelf = caller.device_id === targetDeviceId;

  if (!isSelf && caller.role !== "ADMIN") {
    return errorResponse(403, "FORBIDDEN", "Solo el Admin puede expulsar a otros miembros.");
  }

  const target = await env.DB.prepare(
    "SELECT device_id, role FROM members WHERE family_id = ? AND device_id = ?"
  ).bind(familyId, targetDeviceId).first();
  if (!target) {
    return errorResponse(404, "MEMBER_NOT_FOUND", "Miembro no encontrado.");
  }

  if (target.role === "ADMIN" && !isSelf) {
    return errorResponse(403, "FORBIDDEN", "No se puede expulsar al Admin.");
  }

  if (target.role === "ADMIN" && isSelf) {
    try {
      await env.DB.prepare("DELETE FROM messages WHERE family_id = ?").bind(familyId).run();
    } catch {
      // Compatibilidad si la tabla messages aún no existía
    }
    await env.DB.prepare("DELETE FROM invites WHERE family_id = ?").bind(familyId).run();
    await env.DB.prepare("DELETE FROM members WHERE family_id = ?").bind(familyId).run();
    await env.DB.prepare("DELETE FROM families WHERE id = ?").bind(familyId).run();
  } else {
    await env.DB.prepare(
      "DELETE FROM members WHERE family_id = ? AND device_id = ?"
    ).bind(familyId, targetDeviceId).run();
  }

  return jsonResponse({
    ok: true,
    deleted: targetDeviceId,
    serverTime: Date.now(),
  });
}

async function ensureMessagesTable(env) {
  if (messagesTableReady) return;
  await env.DB.prepare(
    `CREATE TABLE IF NOT EXISTS messages (
      id TEXT PRIMARY KEY,
      family_id TEXT NOT NULL,
      sender_id TEXT NOT NULL,
      recipient_id TEXT NOT NULL DEFAULT '',
      enc_body TEXT NOT NULL,
      enc_mode TEXT NOT NULL DEFAULT 'FAMILY',
      created_at INTEGER NOT NULL,
      FOREIGN KEY (family_id) REFERENCES families(id) ON DELETE CASCADE
    )`
  ).run();
  await env.DB.prepare(
    "CREATE INDEX IF NOT EXISTS idx_messages_family_time ON messages(family_id, created_at)"
  ).run();
  messagesTableReady = true;
}

async function handlePostMessage(request, env, familyId) {
  const caller = await authenticateMember(request, env, familyId);
  await ensureMessagesTable(env);
  const body = await readJsonBody(request);

  const rawRecipient = String(body.recipientId || "").trim();
  const recipientId = rawRecipient ? validateDeviceId(rawRecipient) : "";
  if (recipientId) {
    const dest = await env.DB.prepare(
      "SELECT device_id FROM members WHERE family_id = ? AND device_id = ?"
    ).bind(familyId, recipientId).first();
    if (!dest) {
      return errorResponse(404, "RECIPIENT_NOT_FOUND", "El destinatario no pertenece a esta familia.");
    }
  }

  const encBody = validateCiphertext(body.encBody, true);
  const rawMode = String(body.encMode || "FAMILY").trim().toUpperCase();
  const encMode = rawMode === "ECDH" ? "ECDH" : "FAMILY";

  const now = Date.now();
  const msgId = randomHex(12);

  await env.DB.prepare(
    `INSERT INTO messages (id, family_id, sender_id, recipient_id, enc_body, enc_mode, created_at)
     VALUES (?, ?, ?, ?, ?, ?, ?)`
  ).bind(msgId, familyId, caller.device_id, recipientId, encBody, encMode, now).run();

  await env.DB.prepare(
    "UPDATE members SET last_seen = ? WHERE family_id = ? AND device_id = ?"
  ).bind(now, familyId, caller.device_id).run();

  // Limpieza ligera: conserva 30 días y hasta MAX_MESSAGES_PER_FAMILY mensajes recientes
  const cutoff = now - MESSAGE_RETENTION_MS;
  await env.DB.prepare(
    `DELETE FROM messages
     WHERE family_id = ?
       AND (created_at < ? OR id NOT IN (
         SELECT id FROM messages WHERE family_id = ? ORDER BY created_at DESC LIMIT ?
       ))`
  ).bind(familyId, cutoff, familyId, MAX_MESSAGES_PER_FAMILY).run();

  return jsonResponse({
    ok: true,
    id: msgId,
    senderId: caller.device_id,
    recipientId,
    encMode,
    createdAt: now,
    serverTime: now,
  }, 201);
}

async function handleGetMessages(request, env, familyId, url) {
  const caller = await authenticateMember(request, env, familyId);
  await ensureMessagesTable(env);

  const sinceRaw = Number(url.searchParams.get("since") || "0");
  const since = Number.isFinite(sinceRaw) && sinceRaw > 0 ? Math.floor(sinceRaw) : 0;
  const limitRaw = Number(url.searchParams.get("limit") || "100");
  const limit = Number.isFinite(limitRaw) ? Math.max(1, Math.min(200, Math.floor(limitRaw))) : 100;

  const rows = await env.DB.prepare(
    `SELECT id, sender_id, recipient_id, enc_body, enc_mode, created_at
     FROM messages
     WHERE family_id = ?
       AND created_at > ?
       AND (recipient_id = '' OR sender_id = ? OR recipient_id = ?)
     ORDER BY created_at ASC
     LIMIT ?`
  ).bind(familyId, since, caller.device_id, caller.device_id, limit).all();

  const messages = (rows.results || []).map((r) => ({
    id: r.id,
    senderId: r.sender_id,
    recipientId: r.recipient_id || "",
    encBody: r.enc_body || "",
    encMode: r.enc_mode || "FAMILY",
    createdAt: Number(r.created_at || 0),
  }));

  return jsonResponse({
    ok: true,
    familyId,
    serverTime: Date.now(),
    messages,
  });
}

// --- Autenticación, validación y utilidades criptográficas ---

async function authenticateMember(request, env, familyId) {
  const auth = request.headers.get("Authorization") || "";
  const match = auth.match(/^Bearer\s+([a-fA-F0-9]{32,128})$/);
  if (!match) {
    throw httpError(401, "REVOKED", "Falta el token de autenticación o es inválido.");
  }
  const tokenHash = await sha256Hex(match[1]);
  const member = await env.DB.prepare(
    `SELECT family_id, device_id, role
     FROM members
     WHERE family_id = ? AND token_hash = ?`
  ).bind(familyId, tokenHash).first();
  if (!member) {
    throw httpError(401, "REVOKED", "Tu dispositivo fue revocado o la sesión ya no es válida.");
  }
  return member;
}

async function readJsonBody(request) {
  const text = await request.text();
  if (text.length > MAX_BODY_BYTES) {
    throw httpError(413, "PAYLOAD_TOO_LARGE", "El cuerpo de la solicitud supera el límite permitido.");
  }
  if (!text.trim()) return {};
  try {
    const obj = JSON.parse(text);
    if (!obj || typeof obj !== "object" || Array.isArray(obj)) {
      throw new Error("not object");
    }
    return obj;
  } catch {
    throw httpError(400, "INVALID_JSON", "El cuerpo debe ser un objeto JSON válido.");
  }
}

function validateDeviceId(raw) {
  const id = String(raw || "").trim();
  if (!/^[a-zA-Z0-9_-]{4,64}$/.test(id)) {
    throw httpError(400, "INVALID_DEVICE_ID", "deviceId inválido (4-64 caracteres alfanuméricos, _ o -).");
  }
  return id;
}

function validateCiphertext(raw, required) {
  const val = String(raw || "").trim();
  if (!val) {
    if (required) throw httpError(400, "INVALID_CIPHERTEXT", "Falta un bloque cifrado obligatorio.");
    return "";
  }
  if (val.length > MAX_CIPHERTEXT_LEN || !/^[A-Za-z0-9+/=_-]+$/.test(val)) {
    throw httpError(400, "INVALID_CIPHERTEXT", "Bloque cifrado inválido o demasiado grande.");
  }
  return val;
}

function randomHex(byteCount) {
  const buf = new Uint8Array(byteCount);
  crypto.getRandomValues(buf);
  return Array.from(buf, (b) => b.toString(16).padStart(2, "0")).join("");
}

function randomDigits(count) {
  const buf = new Uint32Array(count);
  crypto.getRandomValues(buf);
  let out = "";
  for (let i = 0; i < count; i++) out += String(buf[i] % 10);
  return out;
}

async function sha256Hex(str) {
  const data = new TextEncoder().encode(str);
  const digest = await crypto.subtle.digest("SHA-256", data);
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, "0")).join("");
}

function timingSafeEqualHex(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

function httpError(status, code, message) {
  const e = new Error(message);
  e.status = status;
  e.code = code;
  return e;
}

function jsonResponse(payload, status = 200) {
  const headers = {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, PUT, DELETE, OPTIONS",
    "Access-Control-Allow-Headers": "Authorization, Content-Type",
  };
  if (status === 204) return new Response(null, { status, headers });
  return new Response(JSON.stringify(payload), { status, headers });
}

function errorResponse(status, error, message) {
  return jsonResponse({ ok: false, error, message }, status);
}
