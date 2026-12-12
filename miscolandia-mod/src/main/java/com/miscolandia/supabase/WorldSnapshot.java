package com.miscolandia.supabase;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class WorldSnapshot {
	public record CatalogTask(String id, String title, String who, boolean req) {}
	public record CatalogEra(String id, String code, String name, List<CatalogTask> tasks) {}
	public record CatalogGuestQuest(String id, String title, String who) {}
	public record CatalogWorkCategory(String id, String name, double pts, boolean decay, boolean unique) {}
	public record CatalogDocType(String id, String label, String prefix) {}

	public int eraIndex;
	public String eraCode = "ERA 0";
	public String eraName = "";
	public int reqDone;
	public int reqTotal;

	public final Set<String> doneTaskIds = new HashSet<>();
	public final Set<String> partialTaskHalves = new HashSet<>();
	public final Set<String> guestQuestMarks = new HashSet<>();
	public final Set<String> auditedWorkIds = new HashSet<>();
	public final Set<String> pendingWorkIds = new HashSet<>();
	public final Set<String> lawIds = new HashSet<>();
	public final Set<String> approvedLawIds = new HashSet<>();
	public final Set<String> contractIds = new HashSet<>();
	public final Set<String> cedulaIds = new HashSet<>();
	public final Set<String> chronicleIds = new HashSet<>();
	public final Set<String> portalIds = new HashSet<>();
	public final Set<String> stationIds = new HashSet<>();
	public final Set<String> loanIds = new HashSet<>();
	public final Set<String> ledgerIds = new HashSet<>();
	public final Set<String> devotionMarks = new HashSet<>();
	public final Set<String> holidayMarks = new HashSet<>();

	public static boolean isTaskDone(JsonObject state, CatalogTask t) {
		JsonObject tasks = state.has("tasks") && state.get("tasks").isJsonObject() ? state.getAsJsonObject("tasks") : null;
		if (tasks == null || !tasks.has(t.id())) return false;
		JsonElement el = tasks.get(t.id());
		if ("ambos".equals(t.who())) {
			if (el.isJsonObject()) {
				JsonObject o = el.getAsJsonObject();
				return boolProp(o, "myth") && boolProp(o, "scad");
			}
			return el.isJsonPrimitive() && el.getAsBoolean();
		}
		if (el.isJsonObject()) return boolProp(el.getAsJsonObject(), t.who());
		return el.isJsonPrimitive() && el.getAsBoolean();
	}

	private static boolean boolProp(JsonObject o, String key) {
		return o != null && o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsBoolean();
	}

	private static String strProp(JsonObject o, String key, String def) {
		return o != null && o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : def;
	}

	public static WorldSnapshot capture(JsonObject state, List<CatalogEra> eras, List<CatalogGuestQuest> quests, SupabaseService supa) {
		WorldSnapshot s = new WorldSnapshot();
		if (state == null) return s;

		SupabaseService.EraSummary era = supa.getCurrentEra(state);
		s.eraIndex = era.index();
		s.eraCode = era.code();
		s.eraName = era.name();
		s.reqDone = era.reqDone();
		s.reqTotal = era.reqTotal();

		JsonObject tasksObj = state.has("tasks") && state.get("tasks").isJsonObject() ? state.getAsJsonObject("tasks") : null;
		for (CatalogEra e : eras) {
			for (CatalogTask t : e.tasks()) {
				if (isTaskDone(state, t)) {
					s.doneTaskIds.add(t.id());
				} else if ("ambos".equals(t.who()) && tasksObj != null && tasksObj.has(t.id()) && tasksObj.get(t.id()).isJsonObject()) {
					JsonObject v = tasksObj.getAsJsonObject(t.id());
					if (boolProp(v, "myth")) s.partialTaskHalves.add(t.id() + "|myth");
					if (boolProp(v, "scad")) s.partialTaskHalves.add(t.id() + "|scad");
				}
			}
		}

		// Guest quests: state.guestTasks[gid][qid]
		JsonObject gt = state.has("guestTasks") && state.get("guestTasks").isJsonObject() ? state.getAsJsonObject("guestTasks") : null;
		JsonArray guests = state.has("guests") && state.get("guests").isJsonArray() ? state.getAsJsonArray("guests") : null;
		if (gt != null && guests != null) {
			for (JsonElement ge : guests) {
				if (!ge.isJsonObject()) continue;
				String gid = strProp(ge.getAsJsonObject(), "id", "");
				if (gid.isBlank() || !gt.has(gid) || !gt.get(gid).isJsonObject()) continue;
				JsonObject book = gt.getAsJsonObject(gid);
				for (CatalogGuestQuest q : quests) {
					if (!book.has(q.id())) continue;
					JsonElement v = book.get(q.id());
					boolean ok = "3".equals(q.who())
						? (v.isJsonObject() && boolProp(v.getAsJsonObject(), "myth") && boolProp(v.getAsJsonObject(), "scad") && boolProp(v.getAsJsonObject(), "guest"))
						: (v.isJsonObject() ? boolProp(v.getAsJsonObject(), "guest") : (v.isJsonPrimitive() && v.getAsBoolean()));
					if (ok) s.guestQuestMarks.add(q.id() + "|" + gid);
				}
			}
		}

		JsonObject eco = state.has("economy") && state.get("economy").isJsonObject() ? state.getAsJsonObject("economy") : null;
		if (eco != null) {
			collectIdsByStatus(eco.getAsJsonArray("works"), "auditada", s.auditedWorkIds);
			collectIdsByStatus(eco.getAsJsonArray("works"), "pendiente", s.pendingWorkIds);
			collectIds(eco.getAsJsonArray("loans"), s.loanIds);
			collectIds(eco.getAsJsonArray("ledger"), s.ledgerIds);
		}

		JsonArray laws = state.has("laws") && state.get("laws").isJsonArray() ? state.getAsJsonArray("laws") : null;
		if (laws != null) {
			for (JsonElement le : laws) {
				if (!le.isJsonObject()) continue;
				JsonObject l = le.getAsJsonObject();
				String id = strProp(l, "id", "");
				if (id.isBlank()) continue;
				s.lawIds.add(id);
				if (!boolProp(l, "repealed")) {
					boolean approved = l.has("review") && l.get("review").isJsonObject()
						? "approved".equals(strProp(l.getAsJsonObject("review"), "status", ""))
						: (l.has("signs") && l.get("signs").isJsonObject() && boolProp(l.getAsJsonObject("signs"), "myth") && boolProp(l.getAsJsonObject("signs"), "scad"));
					if (approved) s.approvedLawIds.add(id);
				}
			}
		}

		collectIds(state.getAsJsonArray("contracts"), s.contractIds);
		collectIds(state.getAsJsonArray("villagers"), s.cedulaIds);
		collectIds(state.getAsJsonArray("chronicles"), s.chronicleIds);
		collectIds(state.getAsJsonArray("portals"), s.portalIds);
		collectIds(state.getAsJsonArray("stations"), s.stationIds);

		if (state.has("devotion") && state.get("devotion").isJsonObject()) {
			for (Map.Entry<String, JsonElement> pe : state.getAsJsonObject("devotion").entrySet()) {
				if (!pe.getValue().isJsonObject()) continue;
				JsonObject node = pe.getValue().getAsJsonObject();
				if (!node.has("marks") || !node.get("marks").isJsonObject()) continue;
				for (Map.Entry<String, JsonElement> me : node.getAsJsonObject("marks").entrySet()) {
					if (me.getValue().isJsonPrimitive() && me.getValue().getAsBoolean()) {
						s.devotionMarks.add(pe.getKey() + "|" + me.getKey());
					}
				}
			}
		}

		if (state.has("holidays") && state.get("holidays").isJsonObject()) {
			for (Map.Entry<String, JsonElement> ye : state.getAsJsonObject("holidays").entrySet()) {
				if (!ye.getValue().isJsonObject()) continue;
				for (Map.Entry<String, JsonElement> he : ye.getValue().getAsJsonObject().entrySet()) {
					if (!he.getValue().isJsonObject()) continue;
					for (Map.Entry<String, JsonElement> te : he.getValue().getAsJsonObject().entrySet()) {
						if ("claimed".equals(te.getKey()) || !te.getValue().isJsonObject()) continue;
						for (Map.Entry<String, JsonElement> pe : te.getValue().getAsJsonObject().entrySet()) {
							if (pe.getValue().isJsonPrimitive() && pe.getValue().getAsBoolean()) {
								s.holidayMarks.add(ye.getKey() + "|" + he.getKey() + "|" + te.getKey() + "|" + pe.getKey());
							}
						}
					}
				}
			}
		}

		return s;
	}

	private static void collectIds(JsonArray arr, Set<String> out) {
		if (arr == null) return;
		for (JsonElement el : arr) {
			if (!el.isJsonObject()) continue;
			String id = strProp(el.getAsJsonObject(), "id", "");
			if (!id.isBlank()) out.add(id);
		}
	}

	private static void collectIdsByStatus(JsonArray arr, String status, Set<String> out) {
		if (arr == null) return;
		for (JsonElement el : arr) {
			if (!el.isJsonObject()) continue;
			JsonObject o = el.getAsJsonObject();
			String id = strProp(o, "id", "");
			if (!id.isBlank() && status.equals(strProp(o, "status", ""))) out.add(id);
		}
	}
}
