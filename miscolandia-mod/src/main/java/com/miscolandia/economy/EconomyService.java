package com.miscolandia.economy;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.miscolandia.supabase.SupabaseService;
import com.miscolandia.supabase.WorldSnapshot;
import com.miscolandia.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class EconomyService {
	private static final double EPS = 1e-9;

	private final SupabaseService supa;

	public EconomyService(SupabaseService supa) {
		this.supa = supa;
	}

	public static double r4(double n) {
		return Math.round((n + 1e-9) * 100.0) / 100.0;
	}

	public Map<String, Double> effectiveWorkPoints(JsonObject state) {
		Map<String, Double> out = new HashMap<>();
		List<WorldSnapshot.CatalogWorkCategory> cats = supa.getWorkCategories();
		Set<String> decayCats = new HashSet<>();
		Set<String> uniqueCats = new HashSet<>();
		for (WorldSnapshot.CatalogWorkCategory c : cats) {
			if (c.decay()) decayCats.add(c.id());
			if (c.unique()) uniqueCats.add(c.id());
		}

		JsonArray worksArr = state != null && state.has("economy") && state.getAsJsonObject("economy").has("works")
			? state.getAsJsonObject("economy").getAsJsonArray("works") : null;
		if (worksArr == null) return out;

		List<JsonObject> audited = new ArrayList<>();
		for (JsonElement el : worksArr) {
			if (!el.isJsonObject()) continue;
			JsonObject w = el.getAsJsonObject();
			if ("auditada".equals(str(w, "status", ""))) audited.add(w);
		}
		audited.sort(Comparator.comparingDouble(w -> num(w, "auditedAt", 0)));

		Map<String, Integer> seen = new HashMap<>();
		for (JsonObject w : audited) {
			String id = str(w, "id", "");
			String owner = str(w, "owner", "");
			String cat = str(w, "cat", "");
			String prod = str(w, "product", "").trim().toLowerCase(Locale.ROOT);
			double pts = num(w, "final", num(w, "proposed", 0));
			String key = owner + "|" + cat + "|" + prod;

			if (uniqueCats.contains(cat)) {
				int prev = seen.getOrDefault(key, 0);
				out.put(id, prev > 0 ? 0.0 : pts);
				seen.put(key, prev + 1);
			} else if (decayCats.contains(cat)) {
				int n = seen.getOrDefault(key, 0);
				seen.put(key, n + 1);
				out.put(id, r4(pts * Math.pow(0.5, n)));
			} else {
				out.put(id, pts);
			}
		}
		return out;
	}

	public double worksPoints(JsonObject state, String side) {
		Map<String, Double> eff = effectiveWorkPoints(state);
		JsonArray worksArr = state != null && state.has("economy") && state.getAsJsonObject("economy").has("works")
			? state.getAsJsonObject("economy").getAsJsonArray("works") : null;
		if (worksArr == null) return 0;
		double sum = 0;
		for (JsonElement el : worksArr) {
			if (!el.isJsonObject()) continue;
			JsonObject w = el.getAsJsonObject();
			if (side.equals(str(w, "owner", "")) && "auditada".equals(str(w, "status", ""))) {
				sum += eff.getOrDefault(str(w, "id", ""), 0.0);
			}
		}
		return r4(sum);
	}

	public double capitalization(JsonObject state, String side) {
		double base = state != null && state.has("settings") ? num(state.getAsJsonObject("settings"), "baseIssue", 100) : 100;
		return r4(base + worksPoints(state, side));
	}

	public double issued(JsonObject state, String cur) {
		JsonObject eco = state != null && state.has("economy") ? state.getAsJsonObject("economy") : null;
		if (eco == null) return 0;
		double sum = eco.has("bank") ? num(eco.getAsJsonObject("bank"), cur, 0) : 0;
		if (eco.has("holdings") && eco.get("holdings").isJsonObject()) {
			for (Map.Entry<String, JsonElement> e : eco.getAsJsonObject("holdings").entrySet()) {
				if (e.getValue().isJsonObject()) sum += num(e.getValue().getAsJsonObject(), cur, 0);
			}
		}
		return r4(sum);
	}

	public double excess(JsonObject state, String cur) {
		String side = "M".equals(cur) ? "myth" : "scad";
		return Math.max(0.0, r4(issued(state, cur) - capitalization(state, side)));
	}

	public double surplus(JsonObject state, String cur) {
		String side = "M".equals(cur) ? "myth" : "scad";
		return Math.max(0.0, r4(capitalization(state, side) - issued(state, cur)));
	}

	public double depth(JsonObject state, String cur) {
		String otherCur = "M".equals(cur) ? "S" : "M";
		String otherSide = "M".equals(otherCur) ? "myth" : "scad";
		double inertia = state != null && state.has("settings") ? Math.max(0, num(state.getAsJsonObject("settings"), "fxInertia", 200)) : 200;
		double bankVal = state != null && state.has("economy") && state.getAsJsonObject("economy").has("bank")
			? num(state.getAsJsonObject("economy").getAsJsonObject("bank"), cur, 0) : 0;
		return bankVal + inertia + excess(state, cur) + worksPoints(state, otherSide) + surplus(state, otherCur);
	}

	/** Precio de 1 M expresado en S (identico a engine.js). */
	public double rate(JsonObject state) {
		double x = depth(state, "M");
		double y = depth(state, "S");
		if (x <= EPS || y <= EPS) return 1.0;
		return y / x;
	}

	public List<String> buildBalanceLines(JsonObject state, String viewerNick) {
		SupabaseService.NationMeta m = supa.nat(state, "myth");
		SupabaseService.NationMeta s = supa.nat(state, "scad");
		double r = rate(state);
		double mH_M = holding(state, "myth", "M");
		double mH_S = holding(state, "myth", "S");
		double sH_M = holding(state, "scad", "M");
		double sH_S = holding(state, "scad", "S");
		JsonObject eco = state != null && state.has("economy") ? state.getAsJsonObject("economy") : new JsonObject();
		double bM = eco.has("bank") ? num(eco.getAsJsonObject("bank"), "M", 0) : 0;
		double bS = eco.has("bank") ? num(eco.getAsJsonObject("bank"), "S", 0) : 0;

		int activeLoans = 0, moras = 0;
		if (eco.has("loans") && eco.get("loans").isJsonArray()) {
			for (JsonElement el : eco.getAsJsonArray("loans")) {
				if (!el.isJsonObject()) continue;
				String st = str(el.getAsJsonObject(), "status", "");
				if (!"pagado".equals(st)) activeLoans++;
				if ("mora".equals(st)) moras++;
			}
		}

		List<String> lines = new ArrayList<>();
		lines.add(String.format(Locale.ROOT, "Cambio vivo: 1 %s = %.3f %s (1 %s = %.3f %s)",
			m.symbol(), r, s.symbol(), s.symbol(), 1.0 / Math.max(0.001, r), m.symbol()));
		lines.add(String.format(Locale.ROOT, "%s: %.2f %s + %.2f %s (techo %.0f)",
			m.nation(), mH_M, m.symbol(), mH_S, s.symbol(), capitalization(state, "myth")));
		lines.add(String.format(Locale.ROOT, "%s: %.2f %s + %.2f %s (techo %.0f)",
			s.nation(), sH_S, s.symbol(), sH_M, m.symbol(), capitalization(state, "scad")));
		lines.add(String.format(Locale.ROOT, "Cámara del Ender: %.2f %s · %.2f %s | Préstamos: %d activos%s",
			bM, m.symbol(), bS, s.symbol(), activeLoans, moras > 0 ? " (" + moras + " mora)" : ""));

		if (viewerNick != null && !viewerNick.isBlank()) {
			String pid = supa.resolvePlayerPid(viewerNick, state);
			if (pid != null && !"myth".equals(pid) && !"scad".equals(pid)) {
				lines.add(String.format(Locale.ROOT, "Tu saldo (%s): %.2f %s · %.2f %s",
					viewerNick, holding(state, pid, "M"), m.symbol(), holding(state, pid, "S"), s.symbol()));
			}
		}
		return lines;
	}

	public List<String> searchPrices(JsonObject state, String query) {
		SupabaseService.NationMeta m = supa.nat(state, "myth");
		SupabaseService.NationMeta s = supa.nat(state, "scad");
		double r = rate(state);
		String q = TextUtil.normalize(query);
		JsonArray prices = state != null && state.has("economy") && state.getAsJsonObject("economy").has("prices")
			? state.getAsJsonObject("economy").getAsJsonArray("prices") : null;
		List<String> out = new ArrayList<>();
		if (prices == null) return out;
		for (JsonElement el : prices) {
			if (!el.isJsonObject()) continue;
			JsonObject p = el.getAsJsonObject();
			String name = str(p, "name", "");
			String seller = str(p, "seller", "myth");
			String unit = str(p, "unit", "u");
			double price = num(p, "price", 0);
			if (!q.isBlank() && !TextUtil.normalize(name + " " + seller).contains(q)) continue;
			boolean isMythSeller = "myth".equals(seller);
			String mainSym = isMythSeller ? m.symbol() : s.symbol();
			String otherSym = isMythSeller ? s.symbol() : m.symbol();
			double eq = isMythSeller ? price * r : price / Math.max(0.001, r);
			out.add(String.format(Locale.ROOT, "%s (%s/%s): %.2f %s (~%.2f %s)", name, unit, supa.ownerLabel(state, seller), price, mainSym, eq, otherSym));
			if (out.size() >= 6) break;
		}
		return out;
	}

	public String convertQuote(JsonObject state, double amount, String curQuery) {
		if (amount <= 0) return "Ingresa un monto positivo.";
		SupabaseService.NationMeta m = supa.nat(state, "myth");
		SupabaseService.NationMeta s = supa.nat(state, "scad");
		double r = rate(state);
		String q = TextUtil.normalize(curQuery);
		boolean fromM = q.isBlank() || q.equals("m") || q.equals(TextUtil.normalize(m.symbol())) || q.startsWith("drac");
		if (fromM) {
			return String.format(Locale.ROOT, "%.2f %s equivalen hoy a %.2f %s (tasa %.3f).", amount, m.symbol(), amount * r, s.symbol(), r);
		}
		return String.format(Locale.ROOT, "%.2f %s equivalen hoy a %.2f %s (tasa %.3f).", amount, s.symbol(), amount / Math.max(0.001, r), m.symbol(), r);
	}

	public List<String> listContracts(JsonObject state) {
		JsonArray arr = state != null && state.has("contracts") && state.get("contracts").isJsonArray()
			? state.getAsJsonArray("contracts") : null;
		List<String> out = new ArrayList<>();
		if (arr == null || arr.isEmpty()) return out;
		int idx = 1;
		for (JsonElement el : arr) {
			if (!el.isJsonObject()) { idx++; continue; }
			JsonObject c = el.getAsJsonObject();
			String status = str(c, "status", "abierto");
			String sym = "S".equals(str(c, "cur", "M")) ? supa.nat(state, "scad").symbol() : supa.nat(state, "myth").symbol();
			String who = supa.pname(state, str(c, "author", ""));
			String ass = str(c, "assignee", "");
			out.add(String.format(Locale.ROOT, "#%d [%s] %s — %.2f %s (de %s%s)",
				idx, status, str(c, "title", "Encargo"), num(c, "reward", 0), sym, who,
				ass.isBlank() ? "" : ", toma: " + supa.pname(state, ass)));
			idx++;
		}
		return out;
	}

	public String handleContractAction(ServerPlayer player, String action, int numOneBased) {
		if (numOneBased < 1) return "Número de encargo inválido (usa 1, 2, ...).";
		int idx = numOneBased - 1;
		JsonObject row = supa.fetchWorld(false);
		if (row == null || !row.has("state")) return "Supabase no disponible.";
		JsonObject state = row.getAsJsonObject("state");
		String pid = supa.resolvePlayerPid(player.getGameProfile().name(), state);
		if (pid == null) return "Tu usuario no está registrado en la web (Soy / Invitados).";

		String[] msgOut = {null};
		boolean ok = supa.mutateWorld(draft -> {
			JsonArray arr = draft.has("contracts") && draft.get("contracts").isJsonArray() ? draft.getAsJsonArray("contracts") : null;
			if (arr == null || idx >= arr.size() || !arr.get(idx).isJsonObject()) {
				msgOut[0] = "No existe el encargo #" + numOneBased + ".";
				return null;
			}
			JsonObject c = arr.get(idx).getAsJsonObject();
			String st = str(c, "status", "abierto");
			String title = str(c, "title", "Encargo");
			String author = str(c, "author", "");
			String assignee = str(c, "assignee", "");
			double reward = num(c, "reward", 0);
			String cur = "S".equals(str(c, "cur", "M")) ? "S" : "M";
			String sym = "S".equals(cur) ? supa.nat(draft, "scad").symbol() : supa.nat(draft, "myth").symbol();

			switch (action) {
				case "aceptar" -> {
					if (!"abierto".equals(st)) { msgOut[0] = "Ese encargo no está abierto (" + st + ")."; return null; }
					if (author.equals(pid)) { msgOut[0] = "No puedes aceptar tu propio encargo."; return null; }
					c.addProperty("assignee", pid);
					c.addProperty("status", "en_curso");
					msgOut[0] = "OK:aceptado:" + title;
					return draft;
				}
				case "entregar" -> {
					if (!pid.equals(assignee)) { msgOut[0] = "Solo quien aceptó el encargo puede marcarlo como entregado."; return null; }
					c.addProperty("status", "entregado");
					msgOut[0] = "OK:entregado:" + title + " (falta !contrato pagar " + numOneBased + " de " + supa.pname(draft, author) + ")";
					return draft;
				}
				case "pagar" -> {
					if (!author.equals(pid)) { msgOut[0] = "Solo " + supa.pname(draft, author) + " puede aprobar y pagar este encargo."; return null; }
					if (assignee.isBlank() || "abierto".equals(st)) { msgOut[0] = "Nadie lo ha aceptado todavía."; return null; }
					JsonObject eco = draft.has("economy") ? draft.getAsJsonObject("economy") : new JsonObject();
					JsonObject holds = eco.has("holdings") ? eco.getAsJsonObject("holdings") : new JsonObject();
					JsonObject fromH = holds.has(author) ? holds.getAsJsonObject(author) : new JsonObject();
					double have = num(fromH, cur, 0);
					if (have + 1e-6 < reward) { msgOut[0] = "Fondos insuficientes (" + String.format(Locale.ROOT, "%.2f", have) + " " + sym + ")."; return null; }
					JsonObject toH = holds.has(assignee) ? holds.getAsJsonObject(assignee) : new JsonObject();
					fromH.addProperty(cur, r4(have - reward));
					toH.addProperty(cur, r4(num(toH, cur, 0) + reward));
					holds.add(author, fromH);
					holds.add(assignee, toH);
					eco.add("holdings", holds);
					c.addProperty("status", "pagado");
					c.addProperty("paidAt", System.currentTimeMillis());

					JsonArray ledger = eco.has("ledger") && eco.get("ledger").isJsonArray() ? eco.getAsJsonArray("ledger") : new JsonArray();
					JsonObject led = new JsonObject();
					led.addProperty("id", "ctr-" + System.currentTimeMillis());
					led.addProperty("at", System.currentTimeMillis());
					led.addProperty("type", "Encargo pagado");
					led.addProperty("text", supa.pname(draft, author) + " -> " + supa.pname(draft, assignee) + ": " + reward + " " + sym + " (" + title + ")");
					ledger.add(led);
					eco.add("ledger", ledger);
					draft.add("economy", eco);
					msgOut[0] = String.format(Locale.ROOT, "OK:pagado:%.2f %s a %s por \"%s\"", reward, sym, supa.pname(draft, assignee), title);
					return draft;
				}
				default -> { msgOut[0] = "Acción inválida."; return null; }
			}
		}, player.getGameProfile().name() + " (!contrato " + action + ")");

		if (!ok && msgOut[0] != null) return msgOut[0];
		return msgOut[0] != null ? msgOut[0] : "No se pudo actualizar el encargo.";
	}

	private static double holding(JsonObject state, String pid, String cur) {
		if (state == null || !state.has("economy") || !state.getAsJsonObject("economy").has("holdings")) return 0;
		JsonObject hs = state.getAsJsonObject("economy").getAsJsonObject("holdings");
		if (!hs.has(pid) || !hs.get(pid).isJsonObject()) return 0;
		return num(hs.getAsJsonObject(pid), cur, 0);
	}

	private static String str(JsonObject o, String k, String def) {
		return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : def;
	}

	private static double num(JsonObject o, String k, double def) {
		try {
			return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsDouble() : def;
		} catch (Exception e) {
			return def;
		}
	}
}
