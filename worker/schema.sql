-- Suricata Family — Esquema SQLite para Cloudflare D1 (Zero-Knowledge E2EE)
-- El servidor nunca almacena claves de cifrado ni nombres, avatares, estados, mensajes o coordenadas en claro.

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

CREATE TABLE IF NOT EXISTS messages (
  id TEXT PRIMARY KEY,
  family_id TEXT NOT NULL,
  sender_id TEXT NOT NULL,
  recipient_id TEXT NOT NULL DEFAULT '',
  enc_body TEXT NOT NULL,
  enc_mode TEXT NOT NULL DEFAULT 'FAMILY',
  created_at INTEGER NOT NULL,
  FOREIGN KEY (family_id) REFERENCES families(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_messages_family_time ON messages(family_id, created_at);
