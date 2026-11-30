// Edge Function: envía una notificación push (Firebase Cloud Messaging) cuando nace un aviso.
//
// La llama la base de datos (disparador trg_notification_push) con SOLO el id del aviso. La función lo
// «toma» una única vez (push_claim: reciente, sin leer y no enviado) y manda a los celulares de esa
// persona un mensaje SIN contenido: id y tipo. El celular pide el texto con su propia sesión, así que
// Google nunca ve nombres, pagos ni documentos. Por eso no hace falta un secreto para llamarla: quien
// la llame desde afuera solo adelantaría un envío que igual iba a ocurrir.
//
// Despliegue: nombre «send-push», «Verify JWT» desactivado.
// Secreto: FIREBASE_SERVICE_ACCOUNT = el archivo JSON de la cuenta de servicio de Firebase (completo).
// Sin ese secreto la función responde «sin configurar» y no toca nada.
import { createClient } from "jsr:@supabase/supabase-js@2";

function projectKey(newVar: string, legacyVar: string): string {
  const raw = Deno.env.get(newVar);
  if (raw) {
    try {
      const dict = JSON.parse(raw) as Record<string, string>;
      const k = dict["default"] ?? Object.values(dict)[0];
      if (k) return k;
    } catch { /* no es JSON */ }
  }
  const legacy = Deno.env.get(legacyVar);
  if (legacy) return legacy;
  throw new Error(`Falta la clave del proyecto (${newVar} / ${legacyVar})`);
}
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

interface ServiceAccount { project_id: string; client_email: string; private_key: string }

const b64url = (data: Uint8Array | string) => {
  const bytes = typeof data === "string" ? new TextEncoder().encode(data) : data;
  return btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
};

// Permiso de Google para enviar (dura 1 hora): se reutiliza mientras la función siga viva
let cached: { token: string; until: number } | null = null;
async function accessToken(sa: ServiceAccount): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  if (cached && cached.until > now + 60) return cached.token;
  const head = b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = b64url(JSON.stringify({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  }));
  const pem = sa.private_key.replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
  const key = await crypto.subtle.importKey(
    "pkcs8", Uint8Array.from(atob(pem), (c) => c.charCodeAt(0)),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"],
  );
  const sig = new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(`${head}.${claim}`)));
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: `${head}.${claim}.${b64url(sig)}` }),
    signal: AbortSignal.timeout(10_000),
  });
  if (!res.ok) throw new Error(`Google rechazó la cuenta de servicio (${res.status})`);
  const data = await res.json() as { access_token: string; expires_in: number };
  cached = { token: data.access_token, until: now + data.expires_in };
  return data.access_token;
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "Método no permitido" }, 405);
  try {
    const raw = Deno.env.get("FIREBASE_SERVICE_ACCOUNT");
    if (!raw) return json({ skipped: "sin configurar" });
    const sa = JSON.parse(raw) as ServiceAccount;
    const { id } = await req.json().catch(() => ({ id: null })) as { id: string | null };
    if (!id || !/^[0-9a-f-]{36}$/i.test(id)) return json({ error: "id inválido" }, 400);

    const token = await accessToken(sa);   // antes de tomarlo: si Google falla, el aviso no se pierde
    const admin = createClient(Deno.env.get("SUPABASE_URL")!, projectKey("SUPABASE_SECRET_KEYS", "SUPABASE_SERVICE_ROLE_KEY"), {
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data, error } = await admin.rpc("push_claim", { p_notification: id });
    if (error) throw new Error(error.message);
    const rows = (data ?? []) as { token: string; kind: string }[];

    const results = await Promise.all(rows.map(async (r) => {
      const res = await fetch(`https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`, {
        method: "POST",
        headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
        body: JSON.stringify({
          message: { token: r.token, data: { id, kind: r.kind }, android: { priority: "HIGH", ttl: "86400s" } },
        }),
        signal: AbortSignal.timeout(10_000),
      });
      // Celular que desinstaló la app: se olvida su token
      if (res.status === 404 || res.status === 410) await admin.rpc("push_drop_token", { p_token: r.token });
      else if (!res.ok) console.error("FCM", res.status, (await res.text()).slice(0, 300));
      return res.ok;
    }));
    return json({ sent: results.filter(Boolean).length, devices: rows.length });
  } catch (e) {
    console.error("send-push", e instanceof Error ? e.message : e);
    return json({ error: "No se pudo enviar" }, 500);
  }
});
