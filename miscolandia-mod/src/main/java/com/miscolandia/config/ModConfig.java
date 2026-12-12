package com.miscolandia.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.miscolandia.MiscolandiaMod;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ModConfig {
	public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	public String supabaseUrl = "";
	public String supabaseAnonKey = "";
	public String worldId = "main";
	public boolean supabaseSyncEnabled = true;
	public int webPollIntervalSec = 10;
	public int heartbeatIntervalSec = 30;
	public boolean announcementsEnabled = true;

	public boolean enforcementEnabled = true;
	public String moderationMode = "equilibrado"; // suave | equilibrado | estricto
	public boolean pvpGuardEnabled = true;
	public boolean punishInfractionClear = false;
	public boolean holidayAtmosphereEnabled = false;
	public String activeSeason = "off"; // off | diciembre | navidad | velitas | halloween | amor_amistad

	public boolean eventsEnabled = true;
	public boolean eventMusicEnabled = true;
	public int eventSlotMinutes = 30;
	public int eventChancePct = 35;
	public int eventMinGapMinutes = 40;

	public List<String> mythPlayers = new ArrayList<>(List.of("MythStorm"));
	public List<String> scadPlayers = new ArrayList<>(List.of("Scadrial0523"));
	public List<String> guestPlayers = new ArrayList<>(List.of("NotOutContext"));

	private transient Path configFile;
	private transient Path stateDir;

	public static ModConfig load(Path gameDir) {
		Path cfgDir = gameDir.resolve("config");
		Path cfgFile = cfgDir.resolve("miscolandia.json");
		Path dataDir = cfgDir.resolve("miscolandia");
		ModConfig cfg = new ModConfig();
		cfg.configFile = cfgFile;
		cfg.stateDir = dataDir;

		try {
			Files.createDirectories(dataDir);
			if (Files.exists(cfgFile)) {
				String raw = Files.readString(cfgFile, StandardCharsets.UTF_8);
				ModConfig loaded = GSON.fromJson(raw, ModConfig.class);
				if (loaded != null) {
					cfg = loaded;
					cfg.configFile = cfgFile;
					cfg.stateDir = dataDir;
					if (cfg.activeSeason == null || cfg.activeSeason.isBlank()) cfg.activeSeason = "off";
					if ("off".equalsIgnoreCase(cfg.activeSeason)) cfg.holidayAtmosphereEnabled = false;
				}
			}
			cfg.seedDefaultsFromWorkspace(gameDir);
			cfg.save();
		} catch (Exception e) {
			MiscolandiaMod.LOGGER.warn("[Config] Error cargando configuracion: {}", e.getMessage());
		}
		return cfg;
	}

	private void seedDefaultsFromWorkspace(Path gameDir) {
		// Seed Supabase from ../supabase-config.js if empty
		if (supabaseUrl.isBlank() || supabaseAnonKey.isBlank()) {
			for (Path cand : List.of(
				gameDir.resolve("..").resolve("supabase-config.js").normalize(),
				gameDir.resolve("supabase-config.js")
			)) {
				if (Files.exists(cand)) {
					try {
						String js = Files.readString(cand, StandardCharsets.UTF_8);
						String url = matchJsProp(js, "url");
						String key = matchJsProp(js, "anonKey");
						String wid = matchJsProp(js, "worldId");
						if (!url.isBlank()) this.supabaseUrl = url;
						if (!key.isBlank()) this.supabaseAnonKey = key;
						if (!wid.isBlank()) this.worldId = wid;
						break;
					} catch (IOException ignored) {}
				}
			}
		}

		// Seed players & toggles from ./moderator-config.json on first setup if lists are default
		Path legacyCfg = gameDir.resolve("moderator-config.json");
		if (Files.exists(legacyCfg)) {
			try {
				JsonObject obj = JsonParser.parseString(Files.readString(legacyCfg, StandardCharsets.UTF_8)).getAsJsonObject();
				if (obj.has("players") && obj.get("players").isJsonObject()) {
					JsonObject p = obj.getAsJsonObject("players");
					readStringList(p, "myth", this.mythPlayers);
					readStringList(p, "scad", this.scadPlayers);
					readStringList(p, "guests", this.guestPlayers);
				}
				if (obj.has("events") && obj.get("events").isJsonObject() && !Files.exists(configFile)) {
					JsonObject ev = obj.getAsJsonObject("events");
					if (ev.has("enabled")) this.eventsEnabled = ev.get("enabled").getAsBoolean();
					if (ev.has("slotMinutes")) this.eventSlotMinutes = Math.max(5, ev.get("slotMinutes").getAsInt());
					if (ev.has("chancePct")) this.eventChancePct = Math.max(0, Math.min(100, ev.get("chancePct").getAsInt()));
					if (ev.has("minGapMinutes")) this.eventMinGapMinutes = Math.max(5, ev.get("minGapMinutes").getAsInt());
				}
			} catch (Exception ignored) {}
		}
	}

	private static void readStringList(JsonObject obj, String key, List<String> target) {
		if (!obj.has(key) || !obj.get(key).isJsonArray()) return;
		List<String> out = new ArrayList<>();
		for (JsonElement el : obj.getAsJsonArray(key)) {
			if (el.isJsonPrimitive()) {
				String s = el.getAsString().trim();
				if (!s.isBlank()) out.add(s);
			}
		}
		if (!out.isEmpty()) {
			target.clear();
			target.addAll(out);
		}
	}

	private static String matchJsProp(String js, String prop) {
		Matcher m = Pattern.compile(prop + "\\s*:\\s*['\"]([^'\"]+)['\"]").matcher(js);
		return m.find() ? m.group(1).trim() : "";
	}

	public synchronized void save() {
		if (configFile == null) return;
		try {
			Files.createDirectories(configFile.getParent());
			Files.writeString(configFile, GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (IOException e) {
			MiscolandiaMod.LOGGER.warn("[Config] No se pudo guardar miscolandia.json: {}", e.getMessage());
		}
	}

	public Path statePath(String name) {
		return stateDir.resolve(name);
	}

	public JsonObject readStateJson(String name) {
		Path p = statePath(name);
		if (!Files.exists(p)) return new JsonObject();
		try {
			JsonElement el = JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8));
			return el != null && el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
		} catch (Exception e) {
			return new JsonObject();
		}
	}

	public synchronized void writeStateJson(String name, JsonObject obj) {
		try {
			Files.createDirectories(stateDir);
			Files.writeString(statePath(name), GSON.toJson(obj), StandardCharsets.UTF_8);
		} catch (IOException e) {
			MiscolandiaMod.LOGGER.warn("[Config] Error escribiendo {}: {}", name, e.getMessage());
		}
	}

	public boolean isMyth(String nick) {
		return nick != null && mythPlayers.stream().anyMatch(p -> p.equalsIgnoreCase(nick));
	}

	public boolean isScad(String nick) {
		return nick != null && scadPlayers.stream().anyMatch(p -> p.equalsIgnoreCase(nick));
	}

	public boolean isFounder(String nick) {
		return isMyth(nick) || isScad(nick);
	}

	public boolean isArchivist(String nick) {
		return nick != null && (nick.equalsIgnoreCase("NotOutContext") || guestPlayers.stream().anyMatch(p -> p.equalsIgnoreCase(nick) && p.toLowerCase().contains("notout")));
	}

	public String roleOf(String nick) {
		if (isMyth(nick)) return "myth";
		if (isScad(nick)) return "scad";
		return "guest";
	}

	public Map<String, String> summaryLines() {
		Map<String, String> m = new LinkedHashMap<>();
		m.put("Supabase", supabaseUrl.isBlank() ? "No configurado" : supabaseUrl + " (worldId=" + worldId + ")");
		m.put("Aduana", enforcementEnabled ? ("Activa (modo " + moderationMode + ")") : "Pausada");
		m.put("PvP", pvpGuardEnabled ? "Bloqueado sin /duelo" : "Libre");
		m.put("Eventos", eventsEnabled ? ("Activos (" + eventChancePct + "% cada " + eventSlotMinutes + "m, pausa " + eventMinGapMinutes + "m)") : "Pausados");
		m.put("Música", eventMusicEnabled ? "Melodías 20 TPS activas" : "Silenciada");
		m.put("Temporada", (!holidayAtmosphereEnabled || "off".equalsIgnoreCase(activeSeason)) ? "Desactivada (manual con /temporada)" : activeSeason.toUpperCase());
		return m;
	}
}
