package com.miscolandia.events;

import com.miscolandia.config.ModConfig;
import com.miscolandia.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;

import java.util.List;
import java.util.Map;

/**
 * Reproductor musical por Resource Pack obligatorio (pistas OGG instrumentales estilo Minecraft)
 * sincronizado con eventos activos y temporadas (/temporada), más campanas reales en momentos clave.
 */
public class SoundChoreographer {
	public record TrackDef(String id, String soundPath, String title, int durationSec) {}

	private static final TrackDef NOCHE_DE_PAZ = new TrackDef("noche_de_paz", "music.noche_de_paz", "Noche de Paz (Instrumental)", 45);
	private static final TrackDef EL_TAMBORILERO = new TrackDef("el_tamborilero", "music.el_tamborilero", "El Tamborilero (Instrumental)", 41);
	private static final TrackDef NAVIDAD_ALEGRE = new TrackDef("navidad_alegre", "music.navidad_alegre", "All I Want for Christmas (Instrumental)", 47);
	private static final TrackDef JINGLE_BELLS = new TrackDef("jingle_bells", "music.jingle_bells", "Jingle Bells & Navidad (Instrumental)", 45);
	private static final TrackDef VILLANCICO_NOVENA = new TrackDef("villancico_novena", "music.villancico_novena", "Tutaina & Campanas · Novena", 38);
	private static final TrackDef VELITAS_AMBIENTE = new TrackDef("velitas_ambiente", "music.velitas_ambiente", "Noche de Velitas (Piano)", 50);
	private static final TrackDef HALLOWEEN_MISTERIO = new TrackDef("halloween_misterio", "music.halloween_misterio", "Noche de Brujas (Órgano)", 34);
	private static final TrackDef FIESTA_COLOMBIA = new TrackDef("fiesta_colombia", "music.fiesta_colombia", "Fiesta de Miscolandia", 34);

	private static final Map<String, TrackDef> TRACKS = Map.ofEntries(
		Map.entry("noche_de_paz", NOCHE_DE_PAZ),
		Map.entry("el_tamborilero", EL_TAMBORILERO),
		Map.entry("navidad_alegre", NAVIDAD_ALEGRE),
		Map.entry("jingle_bells", JINGLE_BELLS),
		Map.entry("villancico_novena", VILLANCICO_NOVENA),
		Map.entry("velitas_ambiente", VELITAS_AMBIENTE),
		Map.entry("halloween_misterio", HALLOWEEN_MISTERIO),
		Map.entry("fiesta_colombia", FIESTA_COLOMBIA)
	);

	private final ModConfig cfg;
	private String activeContextKey = "";
	private List<TrackDef> activePlaylist = List.of();
	private int playlistIndex = 0;
	private TrackDef currentTrack = null;
	private long nextSwitchAtMs = 0L;
	private long manualUntilMs = 0L;

	public SoundChoreographer(ModConfig cfg) {
		this.cfg = cfg;
	}

	public static List<String> allTrackIds() {
		return List.of("navidad_alegre", "noche_de_paz", "el_tamborilero", "jingle_bells",
			"villancico_novena", "velitas_ambiente", "halloween_misterio", "fiesta_colombia");
	}

	public synchronized void reset() {
		this.activeContextKey = "";
		this.activePlaylist = List.of();
		this.playlistIndex = 0;
		this.currentTrack = null;
		this.nextSwitchAtMs = 0L;
		this.manualUntilMs = 0L;
	}

	public synchronized void stopAll(MinecraftServer server) {
		reset();
		TextUtil.stopMusicAll(server);
	}

	public synchronized String playSpecific(MinecraftServer server, String trackId) {
		TrackDef t = TRACKS.get(trackId == null ? "" : trackId.trim().toLowerCase());
		if (t == null) return "Pista desconocida: " + trackId;
		if (server == null) return "Servidor no listo.";
		cfg.eventMusicEnabled = true;
		cfg.save();
		TextUtil.stopMusicAll(server);
		this.currentTrack = t;
		this.activeContextKey = "manual:" + t.id();
		this.activePlaylist = List.of(t);
		this.playlistIndex = 0;
		long now = System.currentTimeMillis();
		this.nextSwitchAtMs = now + (t.durationSec() + 3L) * 1000L;
		this.manualUntilMs = this.nextSwitchAtMs;
		TextUtil.playCustomSoundAll(server, "miscolandia", t.soundPath(), 0.78f, 1.0f);
		TextUtil.broadcastActionBar(server, "♪ Sonando ahora: " + t.title(), ChatFormatting.GOLD);
		return "Reproduciendo: " + t.title() + " (" + t.durationSec() + "s)";
	}

	public synchronized String skipNext(MinecraftServer server) {
		if (server == null) return "Servidor no listo.";
		if (activePlaylist.isEmpty()) {
			return "No hay lista musical activa ahora. Usa /musica <pista> o inicia una temporada/evento.";
		}
		this.manualUntilMs = 0L;
		this.playlistIndex = (playlistIndex + 1) % activePlaylist.size();
		playTrackFromPlaylist(server, activePlaylist.get(playlistIndex));
		return "Siguiente pista: " + currentTrack.title();
	}

	public synchronized String currentStatus() {
		if (!cfg.eventMusicEnabled) return "Música silenciada (/musica on para activar).";
		if (currentTrack == null) return "Sin pista activa ahora (suena automático en temporadas/eventos).";
		long rem = Math.max(0L, (nextSwitchAtMs - System.currentTimeMillis()) / 1000L);
		return "Sonando: " + currentTrack.title() + " (siguiente en " + rem + "s)";
	}

	public synchronized void onPlayerJoin(ServerPlayer p) {
		if (!cfg.eventMusicEnabled || currentTrack == null || p == null) return;
		TextUtil.playCustomSoundPlayer(p, "miscolandia", currentTrack.soundPath(), 0.78f, 1.0f);
		TextUtil.sendActionBar(p, "♪ Sonando: " + currentTrack.title(), ChatFormatting.GOLD);
	}

	public synchronized void onServerTick(MinecraftServer server, String eventId, String seasonId, int serverTick) {
		if (server == null) return;
		if (!cfg.eventMusicEnabled) {
			if (currentTrack != null) {
				TextUtil.stopMusicAll(server);
				reset();
			}
			return;
		}
		if (serverTick % 20 != 0) return;

		long now = System.currentTimeMillis();
		if (manualUntilMs > 0L && now < manualUntilMs) {
			return;
		}
		manualUntilMs = 0L;

		String desiredKey = resolveContextKey(eventId, seasonId);
		List<TrackDef> desiredList = playlistFor(eventId, seasonId);

		if (desiredList.isEmpty()) {
			if (currentTrack != null) {
				TextUtil.stopMusicAll(server);
				reset();
			}
			return;
		}

		if (!desiredKey.equals(activeContextKey)) {
			this.activeContextKey = desiredKey;
			this.activePlaylist = desiredList;
			this.playlistIndex = 0;
			playTrackFromPlaylist(server, activePlaylist.get(0));
			return;
		}

		if (now >= nextSwitchAtMs && !activePlaylist.isEmpty()) {
			this.playlistIndex = (playlistIndex + 1) % activePlaylist.size();
			playTrackFromPlaylist(server, activePlaylist.get(playlistIndex));
		}
	}

	private void playTrackFromPlaylist(MinecraftServer server, TrackDef t) {
		TextUtil.stopMusicAll(server);
		this.currentTrack = t;
		this.nextSwitchAtMs = System.currentTimeMillis() + (t.durationSec() + 4L) * 1000L;
		if (server.getPlayerList().getPlayerCount() > 0) {
			TextUtil.playCustomSoundAll(server, "miscolandia", t.soundPath(), 0.75f, 1.0f);
			TextUtil.broadcastActionBar(server, "♪ " + t.title(), ChatFormatting.GOLD);
		}
	}

	public static void ringRealChurchBells(MinecraftServer server) {
		TextUtil.playSoundAll(server, BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.BELL_BLOCK), 0.85f, 1.05f);
	}

	private static String resolveContextKey(String eventId, String seasonId) {
		if (eventId != null && !eventId.isBlank() && !playlistForEvent(eventId).isEmpty()) {
			return "ev:" + eventId;
		}
		if (seasonId != null && !seasonId.isBlank() && !"off".equalsIgnoreCase(seasonId)) {
			return "season:" + seasonId.toLowerCase();
		}
		return "";
	}

	private static List<TrackDef> playlistFor(String eventId, String seasonId) {
		if (eventId != null && !eventId.isBlank()) {
			List<TrackDef> evList = playlistForEvent(eventId);
			if (!evList.isEmpty()) return evList;
		}
		if (seasonId != null && !seasonId.isBlank() && !"off".equalsIgnoreCase(seasonId)) {
			return switch (seasonId.toLowerCase()) {
				case "diciembre", "navidad" -> List.of(NAVIDAD_ALEGRE, NOCHE_DE_PAZ, EL_TAMBORILERO, JINGLE_BELLS);
				case "velitas" -> List.of(VELITAS_AMBIENTE, NOCHE_DE_PAZ);
				case "halloween" -> List.of(HALLOWEEN_MISTERIO);
				case "amor_amistad" -> List.of(FIESTA_COLOMBIA, VELITAS_AMBIENTE);
				default -> List.of();
			};
		}
		return List.of();
	}

	private static List<TrackDef> playlistForEvent(String eventId) {
		return switch (eventId) {
			case "diciembre_magico", "nochebuena_navidad" -> List.of(NAVIDAD_ALEGRE, NOCHE_DE_PAZ, EL_TAMBORILERO, JINGLE_BELLS);
			case "novena_aguinaldos" -> List.of(VILLANCICO_NOVENA, EL_TAMBORILERO, NOCHE_DE_PAZ);
			case "noche_velitas" -> List.of(VELITAS_AMBIENTE, NOCHE_DE_PAZ);
			case "halloween_brujas", "luna_sangre", "eclipse_sombras" -> List.of(HALLOWEEN_MISTERIO);
			case "veinte_julio", "anio_nuevo", "carnaval_miscolandia", "amor_amistad", "san_valentin" -> List.of(FIESTA_COLOMBIA, VELITAS_AMBIENTE);
			case "aurora_boreal", "vigilia_estelar" -> List.of(VELITAS_AMBIENTE);
			default -> List.of();
		};
	}
}
