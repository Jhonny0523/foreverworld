package com.miscolandia.supabase;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.miscolandia.MiscolandiaMod;
import com.miscolandia.config.ModConfig;
import com.miscolandia.holidays.HolidayCalendar;
import com.miscolandia.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SupabaseService {
	public record EraSummary(int index, String code, String name, int reqDone, int reqTotal) {}
	public record NationMeta(String player, String nation, String currency, String symbol) {}
	public record Highlight(long at, String tag, String text) {}

	private static final Pattern BOT_WRITE_RE = Pattern.compile("\\(pulso\\)|\\(!pagar\\)|\\(!cronica\\)|\\(!portal\\)|\\(!estacion\\)|\\(!contrato|\\(!ofrenda\\)|\\(!estudio\\)|\\(!resumen\\)|\\(mod\\)", Pattern.CASE_INSENSITIVE);
	private static final long HIGHLIGHT_TTL_MS = 12 * 3600_000L;

	private final ModConfig cfg;
	private final HttpClient http;
	private final ScheduledExecutorService scheduler;
	private final List<WorldSnapshot.CatalogEra> eras = new ArrayList<>();
	private final List<WorldSnapshot.CatalogGuestQuest> guestQuests = new ArrayList<>();
	private final List<WorldSnapshot.CatalogWorkCategory> workCategories = new ArrayList<>();
	private final Map<String, WorldSnapshot.CatalogDocType> docTypes = new HashMap<>();
	private int faithMilestonesCount = 5;
	private int reasonMilestonesCount = 5;

	private volatile MinecraftServer server;
	private volatile JsonObject cachedRow;
	private volatile long cachedAt;
	private volatile long lastRev = -1;
	private volatile long lastFullFetchAt;
	private volatile WorldSnapshot lastSnapshot;
	private volatile boolean polling;
	private volatile boolean publishingHeartbeat;
	private volatile String activeEventLabel;
	private final Deque<Highlight> recentHighlights = new ArrayDeque<>();
	private final Deque<String> liveFeed = new ArrayDeque<>();
	private final Deque<String> liveInfractions = new ArrayDeque<>();

	public SupabaseService(ModConfig cfg) {
		this.cfg = cfg;
		this.http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(8))
			.build();
		this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "Miscolandia-Supabase");
			t.setDaemon(true);
			return t;
		});
		loadCatalog();
	}

	private void loadCatalog() {
		try (InputStream in = SupabaseService.class.getResourceAsStream("/fw-catalog.json")) {
			if (in == null) {
				MiscolandiaMod.LOGGER.warn("[Catalog] Falta fw-catalog.json en el JAR");
				return;
			}
			JsonObject root = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
			for (JsonElement e : root.getAsJsonArray("eras")) {
				JsonObject eo = e.getAsJsonObject();
				List<WorldSnapshot.CatalogTask> tasks = new ArrayList<>();
				for (JsonElement te : eo.getAsJsonArray("tasks")) {
					JsonObject to = te.getAsJsonObject();
					tasks.add(new WorldSnapshot.CatalogTask(
						str(to, "id", ""), str(to, "title", ""), str(to, "who", "ambos"), bool(to, "req")
					));
				}
				eras.add(new WorldSnapshot.CatalogEra(str(eo, "id", ""), str(eo, "code", ""), str(eo, "name", ""), tasks));
			}
			for (JsonElement qe : root.getAsJsonArray("guestQuests")) {
				JsonObject qo = qe.getAsJsonObject();
				guestQuests.add(new WorldSnapshot.CatalogGuestQuest(str(qo, "id", ""), str(qo, "title", ""), str(qo, "who", "g")));
			}
			for (JsonElement ce : root.getAsJsonArray("workCategories")) {
				JsonObject co = ce.getAsJsonObject();
				workCategories.add(new WorldSnapshot.CatalogWorkCategory(
					str(co, "id", ""), str(co, "name", ""), num(co, "pts", 10), bool(co, "decay"), bool(co, "unique")
				));
			}
			if (root.has("docTypes") && root.get("docTypes").isJsonObject()) {
				for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("docTypes").entrySet()) {
					JsonObject d = entry.getValue().getAsJsonObject();
					docTypes.put(entry.getKey(), new WorldSnapshot.CatalogDocType(
						str(d, "id", entry.getKey()), str(d, "label", entry.getKey()), str(d, "prefix", "LEY")
					));
				}
			}
			if (root.has("faithMilestones") && root.get("faithMilestones").isJsonArray()) {
				faithMilestonesCount = Math.max(1, root.getAsJsonArray("faithMilestones").size());
			}
			if (root.has("reasonMilestones") && root.get("reasonMilestones").isJsonArray()) {
				reasonMilestonesCount = Math.max(1, root.getAsJsonArray("reasonMilestones").size());
			}
		} catch (Exception e) {
			MiscolandiaMod.LOGGER.warn("[Catalog] Error cargando catalogo: {}", e.getMessage());
		}
	}

	public boolean isConfigured() {
		return cfg.supabaseSyncEnabled && !cfg.supabaseUrl.isBlank() && !cfg.supabaseAnonKey.isBlank();
	}

	public List<WorldSnapshot.CatalogWorkCategory> getWorkCategories() { return workCategories; }
	public int getFaithMilestonesCount() { return faithMilestonesCount; }
	public int getReasonMilestonesCount() { return reasonMilestonesCount; }

	public void start(MinecraftServer srv) {
		this.server = srv;
		if (!isConfigured()) {
			MiscolandiaMod.LOGGER.warn("[Supabase] Sin URL/anonKey configurada en config/miscolandia.json.");
			return;
		}
		scheduler.execute(() -> {
			try {
				JsonObject row = fetchWorld(true);
				if (row != null && row.has("state") && row.get("state").isJsonObject()) {
					lastRev = row.has("rev") ? row.get("rev").getAsLong() : 0;
					lastFullFetchAt = System.currentTimeMillis();
					lastSnapshot = WorldSnapshot.capture(row.getAsJsonObject("state"), eras, guestQuests, this);
					MiscolandiaMod.LOGGER.info("[Supabase] Conectado a Supabase (rev #{}, {})", lastRev, lastSnapshot.eraCode);
				}
			} catch (Exception e) {
				MiscolandiaMod.LOGGER.warn("[Supabase] Error inicial: {}", e.getMessage());
			}
		});

		int pollSec = Math.max(5, cfg.webPollIntervalSec);
		int hbSec = Math.max(15, cfg.heartbeatIntervalSec);
		scheduler.scheduleWithFixedDelay(this::pollOnceSafe, pollSec, pollSec, TimeUnit.SECONDS);
		scheduler.scheduleWithFixedDelay(this::heartbeatSafe, hbSec, hbSec, TimeUnit.SECONDS);
	}

	public void shutdown() {
		scheduler.shutdownNow();
	}

	public void setActiveEventLabel(String label) {
		this.activeEventLabel = label;
	}

	public synchronized void pushFeed(String text) {
		if (text == null || text.isBlank()) return;
		if (liveFeed.size() >= 10) liveFeed.pollFirst();
		liveFeed.addLast(TextUtil.truncate(text, 140));
	}

	public synchronized void pushInfraction(String text) {
		if (text == null || text.isBlank()) return;
		if (liveInfractions.size() >= 8) liveInfractions.pollFirst();
		liveInfractions.addLast(TextUtil.truncate(text, 140));
	}

	public synchronized List<Highlight> getRecentHighlights() {
		long cutoff = System.currentTimeMillis() - HIGHLIGHT_TTL_MS;
		while (!recentHighlights.isEmpty() && recentHighlights.peekFirst().at() < cutoff) {
			recentHighlights.pollFirst();
		}
		return new ArrayList<>(recentHighlights);
	}

	private synchronized void addHighlight(String tag, String text) {
		long now = System.currentTimeMillis();
		if (recentHighlights.size() >= 5) recentHighlights.pollFirst();
		recentHighlights.addLast(new Highlight(now, tag, TextUtil.truncate(text, 140)));
	}

	public Long peekRev() {
		if (!isConfigured()) return null;
		try {
			String q = "/rest/v1/fw_worlds?id=eq." + URLEncoder.encode(cfg.worldId, StandardCharsets.UTF_8) + "&select=rev";
			HttpRequest req = HttpRequest.newBuilder(URI.create(cfg.supabaseUrl.replaceAll("/+$", "") + q))
				.timeout(Duration.ofSeconds(6))
				.header("apikey", cfg.supabaseAnonKey)
				.header("Authorization", "Bearer " + cfg.supabaseAnonKey)
				.GET()
				.build();
			HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
			if (res.statusCode() / 100 != 2) return null;
			JsonArray arr = JsonParser.parseString(res.body()).getAsJsonArray();
			if (arr.isEmpty()) return null;
			return arr.get(0).getAsJsonObject().get("rev").getAsLong();
		} catch (Exception e) {
			return null;
		}
	}

	public JsonObject fetchWorld(boolean force) {
		long now = System.currentTimeMillis();
		if (!force && cachedRow != null && (now - cachedAt) < 12_000L) {
			return cachedRow;
		}
		if (!isConfigured()) return cachedRow;
		try {
			String q = "/rest/v1/fw_worlds?id=eq." + URLEncoder.encode(cfg.worldId, StandardCharsets.UTF_8)
				+ "&select=id,rev,updated_at,updated_by,state";
			HttpRequest req = HttpRequest.newBuilder(URI.create(cfg.supabaseUrl.replaceAll("/+$", "") + q))
				.timeout(Duration.ofSeconds(10))
				.header("apikey", cfg.supabaseAnonKey)
				.header("Authorization", "Bearer " + cfg.supabaseAnonKey)
				.GET()
				.build();
			HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
			if (res.statusCode() / 100 != 2) return cachedRow;
			JsonArray arr = JsonParser.parseString(res.body()).getAsJsonArray();
			if (arr.isEmpty()) return cachedRow;
			JsonObject row = arr.get(0).getAsJsonObject();
			if (row.has("state") && row.get("state").isJsonObject()) {
				cachedRow = row;
				cachedAt = now;
			}
			return row;
		} catch (Exception e) {
			return cachedRow;
		}
	}

	public synchronized boolean mutateWorld(Function<JsonObject, JsonObject> mutator, String updatedBy) {
		if (!isConfigured()) return false;
		JsonObject row = fetchWorld(false);
		if (row == null || !row.has("state") || !row.get("state").isJsonObject()) return false;
		long curRev = row.has("rev") ? row.get("rev").getAsLong() : 1L;
		JsonObject curState = row.getAsJsonObject("state");

		for (int attempt = 0; attempt < 4; attempt++) {
			JsonObject draft = JsonParser.parseString(curState.toString()).getAsJsonObject();
			JsonObject next = mutator.apply(draft);
			if (next == null) return false;

			long now = System.currentTimeMillis();
			next.addProperty("updatedAt", now);
			next.addProperty("updatedBy", updatedBy != null && !updatedBy.isBlank() ? updatedBy : "MiscolandiaMod");

			JsonObject payload = new JsonObject();
			payload.addProperty("p_id", cfg.worldId);
			payload.add("p_state", next);
			payload.addProperty("p_updated_at", now);
			payload.addProperty("p_updated_by", str(next, "updatedBy", "MiscolandiaMod"));
			payload.addProperty("p_expected_rev", curRev);
			payload.addProperty("p_force", false);

			try {
				HttpRequest req = HttpRequest.newBuilder(URI.create(cfg.supabaseUrl.replaceAll("/+$", "") + "/rest/v1/rpc/fw_save_world"))
					.timeout(Duration.ofSeconds(10))
					.header("apikey", cfg.supabaseAnonKey)
					.header("Authorization", "Bearer " + cfg.supabaseAnonKey)
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
					.build();
				HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
				if (res.statusCode() / 100 != 2) return false;
				JsonObject rpc = JsonParser.parseString(res.body()).getAsJsonObject();
				if (bool(rpc, "ok")) {
					JsonObject savedRow = new JsonObject();
					savedRow.addProperty("id", cfg.worldId);
					savedRow.addProperty("rev", rpc.get("rev").getAsLong());
					savedRow.addProperty("updated_at", now);
					savedRow.addProperty("updated_by", str(next, "updatedBy", "MiscolandiaMod"));
					savedRow.add("state", next);
					cachedRow = savedRow;
					cachedAt = now;
					lastRev = savedRow.get("rev").getAsLong();
					return true;
				}
				if ("conflict".equals(str(rpc, "reason", "")) && rpc.has("state") && rpc.get("state").isJsonObject()) {
					curRev = rpc.has("rev") ? rpc.get("rev").getAsLong() : curRev + 1;
					curState = rpc.getAsJsonObject("state");
					continue;
				}
				return false;
			} catch (Exception e) {
				return false;
			}
		}
		return false;
	}

	private void pollOnceSafe() {
		if (polling || server == null || !isConfigured()) return;
		polling = true;
		try {
			long now = System.currentTimeMillis();
			Long rev = peekRev();
			boolean revChanged = rev != null && rev != lastRev;
			boolean periodicRefresh = (now - lastFullFetchAt) >= 60_000L;
			if (!revChanged && !periodicRefresh) return;

			JsonObject row = fetchWorld(true);
			if (row == null || !row.has("state") || !row.get("state").isJsonObject()) return;
			long nextRev = row.has("rev") ? row.get("rev").getAsLong() : 0L;
			lastFullFetchAt = now;
			if (nextRev == lastRev) return;

			JsonObject state = row.getAsJsonObject("state");
			WorldSnapshot prevSnap = lastSnapshot;
			WorldSnapshot nextSnap = WorldSnapshot.capture(state, eras, guestQuests, this);
			String updatedBy = str(row, "updated_by", str(state, "updatedBy", ""));
			lastRev = nextRev;
			lastSnapshot = nextSnap;

			if (prevSnap != null && cfg.announcementsEnabled && !BOT_WRITE_RE.matcher(updatedBy).find()) {
				announceDiffs(prevSnap, nextSnap, state);
			}
		} catch (Exception e) {
			MiscolandiaMod.LOGGER.debug("[WebSync] Poll error: {}", e.getMessage());
		} finally {
			polling = false;
		}
	}

	private void heartbeatSafe() {
		if (publishingHeartbeat || server == null || !isConfigured()) return;
		publishingHeartbeat = true;
		try {
			List<String> onlineNames = new ArrayList<>();
			for (ServerPlayer p : server.getPlayerList().getPlayers()) {
				onlineNames.add(p.getGameProfile().name());
			}
			List<String> feedCopy;
			List<String> infCopy;
			synchronized (this) {
				feedCopy = new ArrayList<>(liveFeed);
				infCopy = new ArrayList<>(liveInfractions);
			}
			JsonObject holSummary = HolidayCalendar.liveSummary();
			String evLabel = activeEventLabel;
			mutateWorld(draft -> {
				JsonObject live = new JsonObject();
				live.addProperty("at", System.currentTimeMillis());
				JsonArray on = new JsonArray();
				onlineNames.forEach(on::add);
				live.add("online", on);
				if (holSummary != null) live.add("holiday", holSummary);
				if (evLabel != null && !evLabel.isBlank()) live.addProperty("activeEvent", evLabel);
				JsonArray fArr = new JsonArray();
				feedCopy.forEach(fArr::add);
				live.add("feed", fArr);
				JsonArray iArr = new JsonArray();
				infCopy.forEach(iArr::add);
				live.add("infractions", iArr);
				draft.add("live", live);
				return draft;
			}, "MiscolandiaMod (pulso)");
		} catch (Exception ignored) {
		} finally {
			publishingHeartbeat = false;
		}
	}

	public void triggerHeartbeatNow() {
		if (isConfigured() && server != null) {
			scheduler.execute(this::heartbeatSafe);
		}
	}

	private void announceDiffs(WorldSnapshot prev, WorldSnapshot next, JsonObject state) {
		List<Runnable> uiActions = new ArrayList<>();

		if (next.eraIndex > prev.eraIndex) {
			String msg = next.eraCode + ": " + next.eraName + " (pregunta al Arquitecto qué se desbloqueó).";
			addHighlight("ERA", msg);
			uiActions.add(() -> {
				TextUtil.broadcastTitle(server, "✦ " + next.eraCode + " DESBLOQUEADA", ChatFormatting.GOLD, next.eraName, ChatFormatting.AQUA, 10, 80, 20);
				TextUtil.broadcastBadge(server, "Era", ChatFormatting.GOLD, msg, ChatFormatting.WHITE);
				TextUtil.playSoundAll(server, "minecraft:ui.toast.challenge_complete", 0.9f, 1.0f);
				TextUtil.spawnCelebrationFireworks(server, 3, new int[]{0xFFD700, 0x55FFFF});
			});
		}

		// Audited works
		JsonArray works = state.has("economy") && state.getAsJsonObject("economy").has("works")
			? state.getAsJsonObject("economy").getAsJsonArray("works") : null;
		if (works != null) {
			for (JsonElement we : works) {
				if (!we.isJsonObject()) continue;
				JsonObject w = we.getAsJsonObject();
				String id = str(w, "id", "");
				String st = str(w, "status", "");
				if (id.isBlank()) continue;
				if ("auditada".equals(st) && !prev.auditedWorkIds.contains(id)) {
					String line = str(w, "name", "Obra") + " (" + ownerLabel(state, str(w, "owner", "")) + ") +" + (int) Math.round(num(w, "final", num(w, "proposed", 0))) + " pts respaldo";
					addHighlight("Obra", line);
					uiActions.add(() -> {
						TextUtil.broadcastTitle(server, "OBRA AUDITADA", ChatFormatting.GOLD, line, ChatFormatting.WHITE, 10, 60, 15);
						TextUtil.broadcastBadge(server, "Archivo", ChatFormatting.GOLD, line, ChatFormatting.WHITE);
						TextUtil.playSoundAll(server, "minecraft:entity.player.levelup", 0.8f, 1.2f);
					});
				} else if ("pendiente".equals(st) && !prev.pendingWorkIds.contains(id)) {
					String line = str(w, "name", "Obra") + " de " + ownerLabel(state, str(w, "owner", "")) + " espera auditoría";
					uiActions.add(() -> {
						TextUtil.broadcastBadge(server, "Archivo", ChatFormatting.YELLOW, line, ChatFormatting.WHITE);
						TextUtil.playSoundAll(server, "minecraft:block.note_block.chime", 0.7f, 1.1f);
					});
				}
			}
		}

		// Approved laws & newly proposed laws
		JsonArray laws = state.getAsJsonArray("laws");
		if (laws != null) {
			for (JsonElement le : laws) {
				if (!le.isJsonObject()) continue;
				JsonObject l = le.getAsJsonObject();
				String id = str(l, "id", "");
				if (id.isBlank()) continue;
				String code = docCode(l);
				String title = str(l, "title", "Norma");
				if (next.approvedLawIds.contains(id) && !prev.approvedLawIds.contains(id)) {
					addHighlight("Norma", code + " — " + title);
					uiActions.add(() -> {
						TextUtil.broadcastBadge(server, "Norma", ChatFormatting.AQUA, "Avalada en web: " + code + " — " + title, ChatFormatting.WHITE);
						TextUtil.playSoundAll(server, "minecraft:block.note_block.pling", 0.7f, 1.3f);
					});
				} else if (!prev.lawIds.contains(id) && !next.approvedLawIds.contains(id)) {
					uiActions.add(() -> TextUtil.broadcastBadge(server, "Norma", ChatFormatting.YELLOW, "Nueva norma en revisión: " + code + " — " + title, ChatFormatting.WHITE));
				}
			}
		}

		// Completed & partial era milestones
		for (WorldSnapshot.CatalogEra e : eras) {
			for (WorldSnapshot.CatalogTask t : e.tasks()) {
				String title = tx(state, t.title());
				if (next.doneTaskIds.contains(t.id()) && !prev.doneTaskIds.contains(t.id())) {
					String line = e.code() + ": " + title;
					addHighlight("Hito", line);
					uiActions.add(() -> {
						TextUtil.broadcastActionBar(server, "✔ Hito " + line, ChatFormatting.GREEN);
						TextUtil.broadcastBadge(server, "Hito", ChatFormatting.GREEN, line, ChatFormatting.WHITE);
						TextUtil.playSoundAll(server, "minecraft:entity.experience_orb.pickup", 0.8f, 1.25f);
						spawnEndRodAll();
					});
				} else if (!next.doneTaskIds.contains(t.id()) && "ambos".equals(t.who())) {
					for (String actor : List.of("myth", "scad")) {
						String k = t.id() + "|" + actor;
						if (next.partialTaskHalves.contains(k) && !prev.partialTaskHalves.contains(k)) {
							String actorName = nat(state, actor).player();
							String otherName = nat(state, "myth".equals(actor) ? "scad" : "myth").player();
							uiActions.add(() -> {
								TextUtil.broadcastBadge(server, "Hito", ChatFormatting.YELLOW,
									actorName + " completó su parte de " + title + " (falta " + otherName + ").", ChatFormatting.WHITE);
								TextUtil.playSoundAll(server, "minecraft:block.note_block.chime", 0.6f, 1.2f);
							});
						}
					}
				}
			}
		}

		// Guest quests
		for (String key : next.guestQuestMarks) {
			if (!prev.guestQuestMarks.contains(key)) {
				String[] parts = key.split("\\|", 2);
				String qid = parts[0];
				String gid = parts.length > 1 ? parts[1] : "";
				String title = guestQuests.stream().filter(q -> q.id().equals(qid)).map(q -> tx(state, q.title())).findFirst().orElse(qid);
				String pname = pname(state, gid);
				addHighlight("Misión", pname + " completó: " + title);
				uiActions.add(() -> {
					TextUtil.broadcastBadge(server, "Invitado", ChatFormatting.AQUA, pname + " completó misión: " + title, ChatFormatting.WHITE);
					TextUtil.playSoundAll(server, "minecraft:entity.experience_orb.pickup", 0.8f, 1.3f);
				});
			}
		}

		// Simple count diffs for cedulas, chronicles, portals, stations, contracts, devotion
		announceNewItems(state.getAsJsonArray("villagers"), prev.cedulaIds, uiActions, "Censo", ChatFormatting.AQUA,
			v -> "Cédula emitida: " + str(v, "name", "Ciudadano") + " (" + ownerLabel(state, str(v, "owner", "")) + ")");
		announceNewItems(state.getAsJsonArray("chronicles"), prev.chronicleIds, uiActions, "Crónica", ChatFormatting.LIGHT_PURPLE,
			c -> "Nueva crónica en web: \"" + str(c, "title", "Crónica") + "\" por " + pname(state, str(c, "author", "")));
		announceNewItems(state.getAsJsonArray("portals"), prev.portalIds, uiActions, "Cartógrafo", ChatFormatting.DARK_AQUA,
			p -> "Portal registrado: " + str(p, "label", "Portal") + " (" + str(p, "ow", "?") + ")");
		announceNewItems(state.getAsJsonArray("stations"), prev.stationIds, uiActions, "Cartógrafo", ChatFormatting.DARK_AQUA,
			s -> "Estación registrada: " + str(s, "name", "Estación") + " (" + str(s, "coords", "?") + ")");
		announceNewItems(state.getAsJsonArray("contracts"), prev.contractIds, uiActions, "Encargo", ChatFormatting.GOLD,
			c -> "Nuevo encargo: " + str(c, "title", "Encargo") + " (" + pname(state, str(c, "author", "")) + ")");

		if (uiActions.isEmpty()) return;
		server.execute(() -> uiActions.forEach(Runnable::run));
	}

	private void announceNewItems(JsonArray arr, Set<String> prevIds, List<Runnable> actions, String badge, ChatFormatting color, Function<JsonObject, String> formatter) {
		if (arr == null) return;
		for (JsonElement el : arr) {
			if (!el.isJsonObject()) continue;
			JsonObject o = el.getAsJsonObject();
			String id = str(o, "id", "");
			if (id.isBlank() || prevIds.contains(id)) continue;
			String text = formatter.apply(o);
			addHighlight(badge, text);
			actions.add(() -> {
				TextUtil.broadcastBadge(server, badge, color, text, ChatFormatting.WHITE);
				TextUtil.playSoundAll(server, "minecraft:block.note_block.chime", 0.6f, 1.15f);
			});
		}
	}

	private void spawnEndRodAll() {
		if (server == null) return;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			p.level().sendParticles(ParticleTypes.END_ROD, p.getX(), p.getY() + 1.2, p.getZ(), 12, 0.5, 0.5, 0.5, 0.04);
		}
	}

	public NationMeta nat(JsonObject state, String side) {
		JsonObject n = state != null && state.has("settings") && state.getAsJsonObject("settings").has("nations")
			&& state.getAsJsonObject("settings").getAsJsonObject("nations").has(side)
			? state.getAsJsonObject("settings").getAsJsonObject("nations").getAsJsonObject(side)
			: null;
		if ("myth".equals(side)) {
			return new NationMeta(
				str(n, "player", "MythStorm"),
				str(n, "nation", "Nueva Alejandría"),
				str(n, "currency", "Dracma"),
				str(n, "symbol", "DR")
			);
		}
		return new NationMeta(
			str(n, "player", "Scadrial0523"),
			str(n, "nation", "Luthadel"),
			str(n, "currency", "Cuarto"),
			str(n, "symbol", "CU")
		);
	}

	public String pname(JsonObject state, String pid) {
		if ("myth".equals(pid) || "scad".equals(pid)) return nat(state, pid).player();
		if ("bank".equals(pid)) return "La Gran Cámara del Ender";
		if (state != null && state.has("guests") && state.get("guests").isJsonArray()) {
			for (JsonElement el : state.getAsJsonArray("guests")) {
				if (!el.isJsonObject()) continue;
				JsonObject g = el.getAsJsonObject();
				if (pid.equals(str(g, "id", ""))) {
					return str(g, "nick", str(g, "name", pid));
				}
			}
		}
		return pid != null && !pid.isBlank() ? pid : "Desconocido";
	}

	public String ownerLabel(JsonObject state, String owner) {
		if ("myth".equals(owner) || "scad".equals(owner)) return nat(state, owner).nation();
		return pname(state, owner);
	}

	public String resolvePlayerPid(String nick, JsonObject state) {
		if (nick == null || nick.isBlank()) return null;
		if (cfg.isMyth(nick)) return "myth";
		if (cfg.isScad(nick)) return "scad";
		if (nick != null && state != null && state.has("guests") && state.get("guests").isJsonArray()) {
			for (JsonElement el : state.getAsJsonArray("guests")) {
				if (!el.isJsonObject()) continue;
				JsonObject g = el.getAsJsonObject();
				if (nick.equalsIgnoreCase(str(g, "nick", "")) || nick.equalsIgnoreCase(str(g, "name", ""))) {
					return str(g, "id", null);
				}
			}
		}
		return null;
	}

	public String resolveParticipantId(JsonObject state, String query) {
		String q = TextUtil.normalize(query);
		if (q.isBlank()) return null;
		if (q.equals("bank") || q.equals("banco") || q.equals("camara")) return "bank";
		NationMeta m = nat(state, "myth");
		NationMeta s = nat(state, "scad");
		if (q.equals("myth") || q.startsWith("myth") || q.contains("alejandr") || q.equals("dr") || q.equals("dracma") || q.equals(TextUtil.normalize(m.player()))) return "myth";
		if (q.equals("scad") || q.startsWith("scad") || q.contains("luthadel") || q.equals("cu") || q.equals("cuarto") || q.equals(TextUtil.normalize(s.player()))) return "scad";
		if (state != null && state.has("guests") && state.get("guests").isJsonArray()) {
			for (JsonElement el : state.getAsJsonArray("guests")) {
				if (!el.isJsonObject()) continue;
				JsonObject g = el.getAsJsonObject();
				String gId = TextUtil.normalize(str(g, "id", ""));
				String gNick = TextUtil.normalize(str(g, "nick", ""));
				if (q.equals(gId) || q.equals(gNick) || (q.equals("noc") && gNick.contains("notout")) || (q.length() >= 3 && gNick.contains(q))) {
					return str(g, "id", null);
				}
			}
		}
		return null;
	}

	public EraSummary getCurrentEra(JsonObject state) {
		if (eras.isEmpty()) return new EraSummary(0, "ERA 0", "Antes del primer bloque", 0, 0);
		int idx = -1;
		for (int i = 0; i < eras.size(); i++) {
			WorldSnapshot.CatalogEra e = eras.get(i);
			boolean missing = e.tasks().stream().anyMatch(t -> t.req() && !WorldSnapshot.isTaskDone(state, t));
			if (missing) {
				idx = i;
				break;
			}
		}
		if (idx < 0) idx = eras.size() - 1;
		WorldSnapshot.CatalogEra era = eras.get(idx);
		int reqTotal = (int) era.tasks().stream().filter(WorldSnapshot.CatalogTask::req).count();
		int reqDone = (int) era.tasks().stream().filter(t -> t.req() && WorldSnapshot.isTaskDone(state, t)).count();
		return new EraSummary(idx, era.code(), tx(state, era.name()), reqDone, reqTotal);
	}

	public String tx(JsonObject state, String input) {
		if (input == null) return "";
		NationMeta m = nat(state, "myth");
		NationMeta s = nat(state, "scad");
		String bank = state != null && state.has("settings") ? str(state.getAsJsonObject("settings"), "bankName", "La Gran Cámara del Ender") : "La Gran Cámara del Ender";
		return input
			.replace("{MYTH}", m.player())
			.replace("{SCAD}", s.player())
			.replace("{NMYTH}", m.nation())
			.replace("{NSCAD}", s.nation())
			.replace("{DR}", m.symbol())
			.replace("{CU}", s.symbol())
			.replace("{BANK}", bank);
	}

	private String docCode(JsonObject law) {
		String dt = str(law, "docType", "ley");
		String prefix = docTypes.containsKey(dt) ? docTypes.get(dt).prefix() : "LEY";
		int num = (int) num(law, "num", 1);
		return String.format("%s %03d", prefix, num);
	}

	public Set<String> getBlockedFarmProducts(JsonObject state, String currentPlayerNick) {
		Set<String> blocked = new HashSet<>();
		if (state == null || !state.has("economy") || !state.getAsJsonObject("economy").has("works")) return blocked;
		JsonArray works = state.getAsJsonObject("economy").getAsJsonArray("works");
		if (works == null) return blocked;
		for (JsonElement el : works) {
			if (!el.isJsonObject()) continue;
			JsonObject w = el.getAsJsonObject();
			if (!"auditada".equals(str(w, "status", "")) || !"granja".equals(str(w, "cat", ""))) continue;
			String owner = str(w, "owner", "");
			String ownerNick = pname(state, owner);
			if (ownerNick.equalsIgnoreCase(currentPlayerNick)) continue;
			String prod = TextUtil.normalize(str(w, "product", "") + " " + str(w, "name", ""));
			if (!prod.isBlank()) blocked.add(prod);
		}
		return blocked;
	}

	public String buildRankingSummary(JsonObject state) {
		EraSummary era = getCurrentEra(state);
		NationMeta m = nat(state, "myth");
		NationMeta s = nat(state, "scad");
		int mWorks = 0, sWorks = 0;
		double mPts = 0, sPts = 0;
		JsonObject eco = state.has("economy") && state.get("economy").isJsonObject() ? state.getAsJsonObject("economy") : new JsonObject();
		if (eco.has("works") && eco.get("works").isJsonArray()) {
			for (JsonElement el : eco.getAsJsonArray("works")) {
				if (!el.isJsonObject()) continue;
				JsonObject w = el.getAsJsonObject();
				if (!"auditada".equals(str(w, "status", ""))) continue;
				double pts = num(w, "final", num(w, "proposed", 0));
				if ("myth".equals(str(w, "owner", ""))) { mWorks++; mPts += pts; }
				if ("scad".equals(str(w, "owner", ""))) { sWorks++; sPts += pts; }
			}
		}
		double mBal = holding(eco, "myth", "M");
		double sBal = holding(eco, "scad", "S");
		int cedulas = state.has("villagers") && state.get("villagers").isJsonArray() ? state.getAsJsonArray("villagers").size() : 0;
		int chronicles = state.has("chronicles") && state.get("chronicles").isJsonArray() ? state.getAsJsonArray("chronicles").size() : 0;
		return String.format(Locale.ROOT,
			"%s (%s, hitos %d/%d) | %s: %d obras (%.0f pts, %.1f %s) | %s: %d obras (%.0f pts, %.1f %s) | Cédulas: %d · Crónicas: %d",
			era.code(), era.name(), era.reqDone(), era.reqTotal(),
			m.nation(), mWorks, mPts, mBal, m.symbol(),
			s.nation(), sWorks, sPts, sBal, s.symbol(),
			cedulas, chronicles);
	}

	public List<String> buildHitosPendingLines(JsonObject state) {
		EraSummary era = getCurrentEra(state);
		List<String> lines = new ArrayList<>();
		if (era.index() < 0 || era.index() >= eras.size()) return lines;
		WorldSnapshot.CatalogEra e = eras.get(era.index());
		lines.add(e.code() + " (" + tx(state, e.name()) + ") — " + era.reqDone() + "/" + era.reqTotal() + " obligatorios:");
		for (WorldSnapshot.CatalogTask t : e.tasks()) {
			if (!WorldSnapshot.isTaskDone(state, t)) {
				lines.add((t.req() ? "• [OBL] " : "◦ [Opc] ") + tx(state, t.title()) + " (" + t.who() + ")");
			}
		}
		return lines;
	}

	public String payCurrency(ServerPlayer fromPlayer, String targetQuery, double amount, String curQuery) {
		if (amount <= 0 || !Double.isFinite(amount)) return "Cantidad inválida.";
		JsonObject row = fetchWorld(false);
		if (row == null || !row.has("state")) return "Supabase no disponible.";
		JsonObject state = row.getAsJsonObject("state");
		String fromPid = resolvePlayerPid(fromPlayer.getGameProfile().name(), state);
		if (fromPid == null) return "No apareces en la web (Soy / Invitados).";
		String toPid = resolveParticipantId(state, targetQuery);
		if (toPid == null || toPid.equals(fromPid)) return "Destinatario no válido: " + targetQuery;

		String curCode = resolveCurrency(state, curQuery, fromPid);
		if (curCode == null) return "Moneda no reconocida (usa DR o CU).";

		double rounded = Math.round(amount * 100.0) / 100.0;
		String[] errOut = {null};
		boolean ok = mutateWorld(draft -> {
			JsonObject eco = draft.has("economy") && draft.get("economy").isJsonObject() ? draft.getAsJsonObject("economy") : new JsonObject();
			JsonObject holds = eco.has("holdings") && eco.get("holdings").isJsonObject() ? eco.getAsJsonObject("holdings") : new JsonObject();
			JsonObject fromH = holds.has(fromPid) && holds.get(fromPid).isJsonObject() ? holds.getAsJsonObject(fromPid) : new JsonObject();
			double have = num(fromH, curCode, 0);
			if (have + 1e-6 < rounded) {
				errOut[0] = "Saldo insuficiente (" + String.format(Locale.ROOT, "%.2f", have) + ").";
				return null;
			}
			JsonObject toH = holds.has(toPid) && holds.get(toPid).isJsonObject() ? holds.getAsJsonObject(toPid) : new JsonObject();
			fromH.addProperty(curCode, Math.round((have - rounded) * 100.0) / 100.0);
			toH.addProperty(curCode, Math.round((num(toH, curCode, 0) + rounded) * 100.0) / 100.0);
			holds.add(fromPid, fromH);
			holds.add(toPid, toH);
			eco.add("holdings", holds);

			JsonArray ledger = eco.has("ledger") && eco.get("ledger").isJsonArray() ? eco.getAsJsonArray("ledger") : new JsonArray();
			JsonObject entry = new JsonObject();
			entry.addProperty("id", "mc-" + System.currentTimeMillis());
			entry.addProperty("at", System.currentTimeMillis());
			entry.addProperty("type", "pago");
			entry.addProperty("from", fromPid);
			entry.addProperty("to", toPid);
			entry.addProperty("cur", curCode);
			entry.addProperty("amount", rounded);
			entry.addProperty("note", "Pago in-game (" + fromPlayer.getGameProfile().name() + ")");
			ledger.add(entry);
			eco.add("ledger", ledger);
			draft.add("economy", eco);
			return draft;
		}, fromPlayer.getGameProfile().name() + " (!pagar)");

		if (!ok) return errOut[0] != null ? errOut[0] : "No se pudo guardar el pago en Supabase.";
		String sym = "M".equals(curCode) ? nat(state, "myth").symbol() : nat(state, "scad").symbol();
		return "OK:" + String.format(Locale.ROOT, "%.2f %s", rounded, sym) + " -> " + ownerLabel(state, toPid);
	}

	private String resolveCurrency(JsonObject state, String curQuery, String fromPid) {
		if (curQuery == null || curQuery.isBlank()) {
			return "scad".equals(fromPid) ? "S" : "M";
		}
		String c = TextUtil.normalize(curQuery);
		String mSym = TextUtil.normalize(nat(state, "myth").symbol());
		String sSym = TextUtil.normalize(nat(state, "scad").symbol());
		if (c.equals("m") || c.equals(mSym) || c.startsWith("drac")) return "M";
		if (c.equals("s") || c.equals(sSym) || c.startsWith("cuar")) return "S";
		return null;
	}

	public boolean publishChronicle(ServerPlayer player, String title, String body) {
		JsonObject row = fetchWorld(false);
		if (row == null || !row.has("state")) return false;
		String pid = resolvePlayerPid(player.getGameProfile().name(), row.getAsJsonObject("state"));
		if (pid == null) pid = player.getGameProfile().name();
		String authorId = pid;
		return mutateWorld(draft -> {
			JsonArray list = draft.has("chronicles") && draft.get("chronicles").isJsonArray() ? draft.getAsJsonArray("chronicles") : new JsonArray();
			JsonObject item = new JsonObject();
			item.addProperty("id", "chr-" + System.currentTimeMillis());
			item.addProperty("at", System.currentTimeMillis());
			item.addProperty("type", "Crónica");
			item.addProperty("author", authorId);
			item.addProperty("title", TextUtil.truncate(title, 90));
			item.addProperty("body", TextUtil.truncate(body, 1500));
			list.add(item);
			draft.add("chronicles", list);
			return draft;
		}, player.getGameProfile().name() + " (!cronica)");
	}

	public boolean saveGeoPoint(ServerPlayer player, boolean isPortal, String name, String lineOrEmpty) {
		int x = (int) Math.floor(player.getX());
		int y = (int) Math.floor(player.getY());
		int z = (int) Math.floor(player.getZ());
		String dim = player.level().dimension().identifier().getPath();
		boolean inNether = dim.contains("nether");
		String coordsOw = inNether ? (x * 8) + ", " + y + ", " + (z * 8) : x + ", " + y + ", " + z;
		String coordsNh = inNether ? x + ", " + y + ", " + z : (x / 8) + ", " + y + ", " + (z / 8);

		JsonObject row = fetchWorld(false);
		String pid = row != null && row.has("state") ? resolvePlayerPid(player.getGameProfile().name(), row.getAsJsonObject("state")) : null;
		String ownerId = pid != null ? pid : player.getGameProfile().name();

		return mutateWorld(draft -> {
			if (isPortal) {
				JsonArray arr = draft.has("portals") && draft.get("portals").isJsonArray() ? draft.getAsJsonArray("portals") : new JsonArray();
				JsonObject p = new JsonObject();
				p.addProperty("id", "prt-" + System.currentTimeMillis());
				p.addProperty("label", TextUtil.truncate(name, 70));
				p.addProperty("ow", coordsOw);
				p.addProperty("nh", coordsNh);
				p.addProperty("owner", ownerId);
				arr.add(p);
				draft.add("portals", arr);
			} else {
				JsonArray arr = draft.has("stations") && draft.get("stations").isJsonArray() ? draft.getAsJsonArray("stations") : new JsonArray();
				JsonObject s = new JsonObject();
				s.addProperty("id", "st-" + System.currentTimeMillis());
				s.addProperty("name", TextUtil.truncate(name, 70));
				s.addProperty("coords", coordsOw);
				s.addProperty("line", TextUtil.truncate(lineOrEmpty == null ? "" : lineOrEmpty, 60));
				s.addProperty("owner", ownerId);
				arr.add(s);
				draft.add("stations", arr);
			}
			return draft;
		}, player.getGameProfile().name() + (isPortal ? " (!portal)" : " (!estacion)"));
	}

	private record GeoCandidate(String label, int x, int z) {}

	public String gpsLookup(ServerPlayer player, String targetQuery) {
		JsonObject row = fetchWorld(false);
		if (row == null || !row.has("state")) return "Supabase no disponible.";
		JsonObject state = row.getAsJsonObject("state");
		String q = TextUtil.normalize(targetQuery);
		int px = (int) Math.floor(player.getX());
		int pz = (int) Math.floor(player.getZ());

		List<GeoCandidate> cands = new ArrayList<>();
		collectGeo(state.getAsJsonArray("portals"), "label", "ow", cands);
		collectGeo(state.getAsJsonArray("stations"), "name", "coords", cands);
		if (state.has("economy") && state.getAsJsonObject("economy").has("works")) {
			collectGeo(state.getAsJsonObject("economy").getAsJsonArray("works"), "name", "coords", cands);
		}
		GeoCandidate hit = cands.stream()
			.filter(c -> TextUtil.normalize(c.label()).contains(q))
			.min(Comparator.comparingInt(c -> (int) Math.hypot(c.x() - px, c.z() - pz)))
			.orElse(null);
		if (hit == null) return "No encontré '" + targetQuery + "' en Portales, Estaciones u Obras de la web.";

		int dx = hit.x() - px;
		int dz = hit.z() - pz;
		int dist = (int) Math.round(Math.hypot(dx, dz));
		String dir = (dz < -10 ? "N" : (dz > 10 ? "S" : "")) + (dx > 10 ? "E" : (dx < -10 ? "O" : ""));
		if (dir.isEmpty()) dir = "aquí mismo";
		return hit.label() + " -> X " + hit.x() + ", Z " + hit.z() + " (Overworld: " + dist + " bloques " + dir
			+ " | Nether: X " + (hit.x() / 8) + ", Z " + (hit.z() / 8) + ")";
	}

	private static void collectGeo(JsonArray arr, String nameKey, String coordKey, List<GeoCandidate> out) {
		if (arr == null) return;
		Pattern numRe = Pattern.compile("-?\\d+");
		for (JsonElement el : arr) {
			if (!el.isJsonObject()) continue;
			JsonObject o = el.getAsJsonObject();
			String label = str(o, nameKey, "");
			String coords = str(o, coordKey, "");
			if (label.isBlank() || coords.isBlank()) continue;
			Matcher m = numRe.matcher(coords);
			List<Integer> nums = new ArrayList<>();
			while (m.find() && nums.size() < 3) {
				try { nums.add(Integer.parseInt(m.group())); } catch (NumberFormatException ignored) {}
			}
			if (nums.size() >= 3) out.add(new GeoCandidate(label, nums.get(0), nums.get(2)));
			else if (nums.size() == 2) out.add(new GeoCandidate(label, nums.get(0), nums.get(1)));
		}
	}

	private static double holding(JsonObject eco, String pid, String cur) {
		if (!eco.has("holdings") || !eco.get("holdings").isJsonObject()) return 0;
		JsonObject hs = eco.getAsJsonObject("holdings");
		if (!hs.has(pid) || !hs.get(pid).isJsonObject()) return 0;
		return num(hs.getAsJsonObject(pid), cur, 0);
	}

	private static String str(JsonObject o, String key, String def) {
		return o != null && o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : def;
	}

	private static double num(JsonObject o, String key, double def) {
		try {
			return o != null && o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsDouble() : def;
		} catch (Exception e) {
			return def;
		}
	}

	private static boolean bool(JsonObject o, String key) {
		return o != null && o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsBoolean();
	}
}
