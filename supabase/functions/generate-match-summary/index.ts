// Edge Function: genera el BORRADOR del resumen del partido con Gemini.
// Despliegue sin CLI: Dashboard → Edge Functions → Deploy a new function → Via Editor,
//   nombre «generate-match-summary», pegar este archivo y Deploy. Desactivar «Verify JWT»:
//   la función valida al usuario por su cuenta.
// Secretos (NUNCA en el APK ni en el repo), en Edge Functions → Secrets:
//   GEMINI_API_KEY = clave de Google AI Studio
//   GEMINI_MODEL   = gemini-3.6-flash   (opcional; es el valor por defecto)
// Variables que Supabase inyecta solas: SUPABASE_URL y las claves nuevas en JSON
//   (SUPABASE_SECRET_KEYS / SUPABASE_PUBLISHABLE_KEYS). Se aceptan también las heredadas
//   SUPABASE_SERVICE_ROLE_KEY / SUPABASE_ANON_KEY si el proyecto aún las tiene.
import { createClient } from "jsr:@supabase/supabase-js@2";

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};
// Lee una clave nueva (diccionario JSON, entrada "default") o la heredada.
function projectKey(newVar: string, legacyVar: string): string {
  const raw = Deno.env.get(newVar);
  if (raw) {
    try {
      const dict = JSON.parse(raw) as Record<string, string>;
      const k = dict["default"] ?? Object.values(dict)[0];
      if (k) return k;
    } catch { /* no es JSON: se ignora */ }
  }
  const legacy = Deno.env.get(legacyVar);
  if (legacy) return legacy;
  throw new Error(`Falta la clave del proyecto (${newVar} / ${legacyVar})`);
}

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...CORS, "Content-Type": "application/json" } });
// Los errores «de negocio» van con 200 y un campo «error»: la app muestra solo el motivo, en español,
// en vez del texto técnico de un fallo HTTP.
const fail = (error: string) => json({ error });

const SYSTEM_PROMPT = `Eres un redactor deportivo para una academia de fútbol formativo.
Recibirás ÚNICAMENTE una lista cronológica de eventos de un partido en formato JSON.
REGLAS ESTRICTAS:
- Usa solo la información del JSON. No inventes jugadas, jugadores, minutos, resultados, clima, público ni emociones.
- Los jugadores aparecen con seudónimos (J1, J2, R1...). Mantén esos seudónimos tal cual, sin cambiarlos ni deducir nombres.
- Si un evento no tiene jugador ("actor"), redáctalo sin mencionar a nadie.
- Si algún dato no está en el JSON, no lo menciones.
- Los eventos "own_goal": true son goles en contra.
- Escribe en español, tono positivo y respetuoso, 1 o 2 párrafos breves, empezando por el resultado final.
- No des consejos, no juzgues a los jugadores ni a los árbitros.`;

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  try {
    const url = Deno.env.get("SUPABASE_URL")!;
    const admin = createClient(url, projectKey("SUPABASE_SECRET_KEYS", "SUPABASE_SERVICE_ROLE_KEY"), {
      auth: { persistSession: false, autoRefreshToken: false },
    });

    // 1) Autenticación del usuario que llama
    const authHeader = req.headers.get("Authorization") ?? "";
    const token = authHeader.replace(/^Bearer\s+/i, "");
    const { data: u, error: ue } = await admin.auth.getUser(token);
    if (ue || !u?.user) return json({ error: "No autenticado" }, 401);

    const { match_id } = await req.json();
    if (!match_id) return json({ error: "Falta match_id" }, 400);

    // 2) Autorización: solo el DT del equipo y solo si el partido está finalizado
    const userClient = createClient(url, projectKey("SUPABASE_PUBLISHABLE_KEYS", "SUPABASE_ANON_KEY"), {
      global: { headers: { Authorization: authHeader } },
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: ok, error: oe } = await userClient.rpc("can_generate_summary", { p_match: match_id });
    if (oe) return fail(`No se pudo verificar el permiso: ${oe.message}`);
    if (ok !== true) return fail("Solo el DT puede generar el resumen de un partido finalizado");

    // 2b) Plan de la academia (migración 023): Básico no tiene IA; Black 3 y Gold 15 usos cada
    //     3 días por entrenador. Si no hay cupo, el servidor responde con el motivo y la fecha.
    const { error: qe } = await userClient.rpc("ai_quota_check", { p_match: match_id });
    if (qe) return fail(qe.message);

    // 3) Datos para la IA: SIN nombres (seudónimos J1.. / R1..)
    const { data: payload, error: pe } = await admin.rpc("build_ai_payload", { p_match: match_id });
    if (pe || !payload) return fail("No se pudieron leer los eventos");
    if (!payload.events?.length) return fail("El partido no tiene eventos registrados");

    // 4) Llamada a Gemini (REST)
    const model = Deno.env.get("GEMINI_MODEL") || "gemini-3.6-flash";
    const apiKey = Deno.env.get("GEMINI_API_KEY");
    if (!apiKey) return fail("Falta el secreto GEMINI_API_KEY en Edge Functions → Secrets");
    // Pseudónimos que existen de verdad en los eventos (verificación anti-alucinación del paso 5)
    const known = new Set<string>();
    for (const e of payload.events) {
      if (e.actor) known.add(e.actor);
      for (const k of ["assist", "player_in", "player_out"]) if (e.details?.[k]) known.add(e.details[k]);
    }

    // Redactar 1–2 párrafos es una tarea simple: se pide pensar poco (responde en segundos en vez de
    // medio minuto). Si el modelo no acepta esa opción, se repite sin ella.
    const call = (thinking: boolean) => fetch(`https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
      signal: AbortSignal.timeout(30_000),
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: SYSTEM_PROMPT }] },
        contents: [{ role: "user", parts: [{ text: JSON.stringify(payload) }] }],
        // El razonamiento interno consume del límite de salida; por eso el límite es amplio.
        generationConfig: { maxOutputTokens: 4096, ...(thinking ? { thinkingConfig: { thinkingLevel: "low" } } : {}) },
      }),
    });

    // Hasta 2 intentos: la IA a veces responde 503 (saturada), tarda de más, viene vacía o cita a un
    // jugador que no existe. Antes cualquiera de esos casos era un error para el DT.
    let text = "";
    let problem = "La IA no respondió. Intenta de nuevo en un momento.";
    for (let attempt = 0; attempt < 2 && !text; attempt++) {
      if (attempt > 0) await new Promise((ok) => setTimeout(ok, 1200));
      let r: Response;
      try {
        r = await call(true);
        if (r.status === 400) r = await call(false);
      } catch {
        problem = "La IA tardó demasiado. Intenta de nuevo en un momento.";
        continue;
      }
      if (r.status === 429) {
        problem = "La IA está saturada. Intenta de nuevo en un minuto.";
        break;
      }
      if (!r.ok) {
        console.error("gemini", r.status, (await r.text()).slice(0, 500));
        problem = r.status >= 500
          ? "La IA está ocupada en este momento. Intenta de nuevo en un minuto."
          : `Error del proveedor de IA (${r.status}). Revisa GEMINI_API_KEY y GEMINI_MODEL.`;
        if (r.status < 500) break;
        continue;
      }
      const g = await r.json();
      const parts: { text?: string; thought?: boolean }[] = g?.candidates?.[0]?.content?.parts ?? [];
      const candidate = parts.filter((p) => !p.thought).map((p) => p.text ?? "").join("").trim();
      // 5) Verificación anti-alucinación (mínima): los seudónimos citados deben existir en los eventos
      const invented = (candidate.match(/\b[JR]\d+\b/g) ?? []).filter((x) => !known.has(x));
      if (!candidate) problem = "La IA no devolvió texto. Intenta de nuevo.";
      else if (invented.length) problem = "La IA citó jugadores que no existen. Intenta de nuevo.";
      else text = candidate;
    }
    if (!text) return fail(problem);
    // Pendiente: validar también minutos y marcador citados contra payload.events / payload.match.

    // 6) Restituir nombres (menores = "Nombre + inicial") y guardar el borrador (máx. 3 regeneraciones)
    const { data: rendered, error: re } = await admin.rpc("render_ai_text", { p_match: match_id, p_text: text });
    if (re) return fail("No se pudo preparar el texto");
    const { data: summaryId, error: se } = await admin.rpc("upsert_ai_summary", {
      p_match: match_id, p_text: rendered, p_model: model,
    });
    if (se) return fail(se.message);
    // 7) Recién ahora se descuenta el uso: si la IA o el guardado fallaron, no se gastó nada
    await admin.rpc("ai_usage_record", { p_user: u.user.id, p_match: match_id, p_feature: "match_summary" });
    return json({ summary_id: summaryId, text: rendered });
  } catch (e) {
    console.error(e);
    return fail("No se pudo generar el resumen. Intenta de nuevo en un momento.");
  }
});
