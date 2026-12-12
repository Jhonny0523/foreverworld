package com.miscolandia.commands;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.miscolandia.config.ModConfig;
import com.miscolandia.economy.EconomyService;
import com.miscolandia.enforcement.CustomsEnforcer;
import com.miscolandia.events.EventEngine;
import com.miscolandia.events.SoundChoreographer;
import com.miscolandia.holidays.HolidayCalendar;
import com.miscolandia.presentation.SlidePresenter;
import com.miscolandia.religion.ReligionService;
import com.miscolandia.scribe.ScribeService;
import com.miscolandia.supabase.SupabaseService;
import com.miscolandia.util.TextUtil;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MiscolandiaCommands {
	private static final Pattern SACRED_ITEM_RE = Pattern.compile("(?:candle|poppy|dandelion|cornflower|lily|rose|orchid|tulip|allium|amethyst|lapis|quartz|gold|emerald|diamond|lantern|honeycomb)");
	private static final Pattern STUDY_ITEM_RE = Pattern.compile("(?:book|writable_book|written_book|paper|compass|map|spyglass|feather|ink_sac|glow_ink_sac|clock)");
	private static final long OFFERING_COOLDOWN_MS = 10 * 60_000L;

	private final ModConfig cfg;
	private final SupabaseService supa;
	private final CustomsEnforcer enforcer;
	private final EventEngine events;
	private final EconomyService economy;
	private final ReligionService religion;
	private final SlidePresenter slides;
	private final Map<String, Long> offeringCooldowns = new ConcurrentHashMap<>();

	public MiscolandiaCommands(ModConfig cfg, SupabaseService supa, CustomsEnforcer enforcer, EventEngine events, EconomyService economy, ReligionService religion, SlidePresenter slides) {
		this.cfg = cfg;
		this.supa = supa;
		this.enforcer = enforcer;
		this.events = events;
		this.economy = economy;
		this.religion = religion;
		this.slides = slides;
	}

	public void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("miscolandia")
			.executes(ctx -> { showOverview(ctx.getSource()); return 1; })
			.then(Commands.literal("estado").executes(ctx -> { showOverview(ctx.getSource()); return 1; }))
			.then(Commands.literal("cancelar").executes(ctx -> {
				int n = slides.cancelAll();
				reply(ctx.getSource(), "Miscolandia", ChatFormatting.YELLOW, n > 0 ? "Presentación cancelada (" + n + " paso(s))." : "No había presentación activa.");
				return 1;
			}))
			.then(Commands.literal("slides")
				.then(Commands.argument("spec", StringArgument.greedyString())
					.executes(ctx -> {
						if (!isFounderOrConsole(ctx.getSource())) return 0;
						List<SlidePresenter.Slide> list = SlidePresenter.parseCustom(StringArgument.getString(ctx, "spec"));
						if (list.isEmpty()) {
							reply(ctx.getSource(), "Slides", ChatFormatting.RED, "Usa: /miscolandia slides Título 1 | Sub 1 | Chat 1 ;; Título 2 | Sub 2");
							return 0;
						}
						slides.startSlides(list);
						reply(ctx.getSource(), "Slides", ChatFormatting.GOLD, "Reproduciendo " + list.size() + " pantalla(s) en el servidor.");
						return 1;
					}))));

		d.register(Commands.literal("ranking").executes(ctx -> { cmdRanking(ctx.getSource()); return 1; }));
		d.register(Commands.literal("hitos").executes(ctx -> { cmdHitos(ctx.getSource()); return 1; }));
		d.register(Commands.literal("obras").executes(ctx -> { cmdObras(ctx.getSource()); return 1; }));
		d.register(Commands.literal("yo").executes(ctx -> { cmdYo(ctx.getSource()); return 1; }));
		d.register(Commands.literal("expediente")
			.executes(ctx -> { cmdExpediente(ctx.getSource(), null); return 1; })
			.then(Commands.argument("jugador", StringArgument.word())
				.executes(ctx -> { cmdExpediente(ctx.getSource(), StringArgument.getString(ctx, "jugador")); return 1; })));

		d.register(Commands.literal("duelo")
			.executes(ctx -> { cmdDuel(ctx.getSource(), "10"); return 1; })
			.then(Commands.argument("arg", StringArgument.word())
				.executes(ctx -> { cmdDuel(ctx.getSource(), StringArgument.getString(ctx, "arg")); return 1; })));

		d.register(Commands.literal("trato")
			.executes(ctx -> { cmdTrade(ctx.getSource(), "5"); return 1; })
			.then(Commands.argument("arg", StringArgument.word())
				.executes(ctx -> { cmdTrade(ctx.getSource(), StringArgument.getString(ctx, "arg")); return 1; })));

		d.register(Commands.literal("mod")
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdModToggle(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; })));

		d.register(Commands.literal("saldo").executes(ctx -> { cmdSaldo(ctx.getSource()); return 1; }));
		d.register(Commands.literal("banco").executes(ctx -> { cmdSaldo(ctx.getSource()); return 1; }));
		d.register(Commands.literal("precio")
			.executes(ctx -> { cmdPrecio(ctx.getSource(), ""); return 1; })
			.then(Commands.argument("item", StringArgument.greedyString())
				.executes(ctx -> { cmdPrecio(ctx.getSource(), StringArgument.getString(ctx, "item")); return 1; })));
		d.register(Commands.literal("cambio")
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdCambio(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; })));
		d.register(Commands.literal("contrato")
			.executes(ctx -> { cmdContrato(ctx.getSource(), ""); return 1; })
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdContrato(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; })));
		d.register(Commands.literal("contratos")
			.executes(ctx -> { cmdContrato(ctx.getSource(), ""); return 1; }));

		d.register(Commands.literal("fe").executes(ctx -> { cmdFe(ctx.getSource()); return 1; }));
		d.register(Commands.literal("religion").executes(ctx -> { cmdFe(ctx.getSource()); return 1; }));
		d.register(Commands.literal("altar")
			.executes(ctx -> { cmdSanctuary(ctx.getSource(), "altar", "lista"); return 1; })
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdSanctuary(ctx.getSource(), "altar", StringArgument.getString(ctx, "args")); return 1; })));
		d.register(Commands.literal("academia")
			.executes(ctx -> { cmdSanctuary(ctx.getSource(), "academia", "lista"); return 1; })
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdSanctuary(ctx.getSource(), "academia", StringArgument.getString(ctx, "args")); return 1; })));
		d.register(Commands.literal("bendicion").executes(ctx -> { cmdBendicion(ctx.getSource()); return 1; }));

		d.register(Commands.literal("anuncios")
			.executes(ctx -> { reply(ctx.getSource(), "Web", ChatFormatting.AQUA, "Anuncios Web→MC: " + (cfg.announcementsEnabled ? "ACTIVOS" : "SILENCIADOS")); return 1; })
			.then(Commands.argument("estado", StringArgument.word())
				.executes(ctx -> { cmdAnuncios(ctx.getSource(), StringArgument.getString(ctx, "estado")); return 1; })));

		d.register(Commands.literal("permiso")
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdPermiso(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; })));

		d.register(Commands.literal("pagar")
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdPagar(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; })));

		d.register(Commands.literal("cronica")
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdCronica(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; })));

		d.register(Commands.literal("portal")
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdPortal(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; })));

		d.register(Commands.literal("estacion")
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdEstacion(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; })));

		d.register(Commands.literal("gps")
			.then(Commands.argument("destino", StringArgument.greedyString())
				.executes(ctx -> { cmdGps(ctx.getSource(), StringArgument.getString(ctx, "destino")); return 1; })));

		d.register(Commands.literal("fiesta").executes(ctx -> { cmdFiesta(ctx.getSource()); return 1; }));
		d.register(Commands.literal("ofrenda").executes(ctx -> { cmdOffering(ctx.getSource(), "fe"); return 1; }));
		d.register(Commands.literal("estudio").executes(ctx -> { cmdOffering(ctx.getSource(), "razon"); return 1; }));

		d.register(Commands.literal("evento")
			.executes(ctx -> { reply(ctx.getSource(), "Eventos", ChatFormatting.GOLD, events.statusText()); return 1; })
			.then(Commands.literal("lista")
				.executes(ctx -> { cmdEventoLista(ctx.getSource(), "todos"); return 1; })
				.then(Commands.argument("categoria", StringArgument.word())
					.suggests(suggestWords(List.of("todos", "era1", "era2", "combate", "cosmos", "mundo", "festivos")))
					.executes(ctx -> { cmdEventoLista(ctx.getSource(), StringArgument.getString(ctx, "categoria")); return 1; })))
			.then(Commands.literal("lanzar")
				.then(Commands.argument("id", StringArgument.word())
					.suggests(suggestWords(EventEngine.allIds()))
					.executes(ctx -> {
						if (!isFounderOrConsole(ctx.getSource())) return 0;
						reply(ctx.getSource(), "Eventos", ChatFormatting.GOLD, events.startEventById(StringArgument.getString(ctx, "id")));
						return 1;
					})))
			.then(Commands.literal("aleatorio")
				.executes(ctx -> {
					if (!isFounderOrConsole(ctx.getSource())) return 0;
					reply(ctx.getSource(), "Eventos", ChatFormatting.GOLD, events.startRandomEvent());
					return 1;
				}))
			.then(Commands.literal("detener")
				.executes(ctx -> {
					if (!isFounderOrConsole(ctx.getSource())) return 0;
					boolean stopped = events.stopActiveEvent(true);
					reply(ctx.getSource(), "Eventos", ChatFormatting.YELLOW, stopped ? "Evento detenido y entidades limpiadas." : "No había evento activo.");
					return 1;
				}))
			.then(Commands.literal("on")
				.executes(ctx -> { cmdEventoToggle(ctx.getSource(), true); return 1; }))
			.then(Commands.literal("off")
				.executes(ctx -> { cmdEventoToggle(ctx.getSource(), false); return 1; }))
			.then(Commands.literal("musica")
				.then(Commands.argument("estado", StringArgument.word())
					.suggests(suggestWords(List.of("on", "off")))
					.executes(ctx -> { cmdEventoMusica(ctx.getSource(), StringArgument.getString(ctx, "estado")); return 1; })))
			.then(Commands.literal("config")
				.then(Commands.argument("args", StringArgument.greedyString())
					.executes(ctx -> { cmdEventoConfig(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; }))));

		d.register(Commands.literal("temporada")
			.executes(ctx -> { cmdTemporada(ctx.getSource(), ""); return 1; })
			.then(Commands.argument("modo", StringArgument.word())
				.suggests(suggestWords(List.of("diciembre", "navidad", "velitas", "halloween", "amor_amistad", "derretir", "off")))
				.executes(ctx -> { cmdTemporada(ctx.getSource(), StringArgument.getString(ctx, "modo")); return 1; })));

		List<String> musicArgs = new ArrayList<>(SoundChoreographer.allTrackIds());
		musicArgs.addAll(List.of("siguiente", "stop", "on", "off"));
		d.register(Commands.literal("musica")
			.executes(ctx -> { cmdMusica(ctx.getSource(), ""); return 1; })
			.then(Commands.argument("accion", StringArgument.word())
				.suggests(suggestWords(musicArgs))
				.executes(ctx -> { cmdMusica(ctx.getSource(), StringArgument.getString(ctx, "accion")); return 1; })));

		d.register(Commands.literal("novedades")
			.executes(ctx -> { cmdNovedades(ctx.getSource(), ""); return 1; })
			.then(Commands.argument("arg", StringArgument.word())
				.executes(ctx -> { cmdNovedades(ctx.getSource(), StringArgument.getString(ctx, "arg")); return 1; })));

		d.register(Commands.literal("certificado")
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdCertificado(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; })));

		d.register(Commands.literal("papel")
			.then(Commands.argument("args", StringArgument.greedyString())
				.executes(ctx -> { cmdPapel(ctx.getSource(), StringArgument.getString(ctx, "args")); return 1; })));

		d.register(Commands.literal("colores").executes(ctx -> { cmdColores(ctx.getSource()); return 1; }));
	}

	/**
	 * Maneja comandos escritos con "!" en el chat. Devuelve true si el mod lo manejó y no debe ir al chat público.
	 */
	public boolean handleChatBang(ServerPlayer player, String rawMsg) {
		String body = rawMsg.substring(1).trim();
		if (body.isBlank()) return false;
		int sp = body.indexOf(' ');
		String cmd = (sp < 0 ? body : body.substring(0, sp)).toLowerCase();
		String arg = sp < 0 ? "" : body.substring(sp + 1).trim();
		CommandSourceStack src = player.createCommandSourceStack();

		return switch (cmd) {
			case "miscolandia" -> { handleMiscolandiaArg(src, arg); yield true; }
			case "ranking", "estadisticas", "stats", "marcador", "top" -> { cmdRanking(src); yield true; }
			case "hitos" -> { cmdHitos(src); yield true; }
			case "obras" -> { cmdObras(src); yield true; }
			case "yo" -> { cmdYo(src); yield true; }
			case "expediente" -> { cmdExpediente(src, arg); yield true; }
			case "duelo", "pvp" -> { cmdDuel(src, arg.isBlank() ? "10" : arg); yield true; }
			case "trato" -> { cmdTrade(src, arg.isBlank() ? "5" : arg); yield true; }
			case "mod" -> { cmdModToggle(src, arg); yield true; }
			case "anuncios" -> { cmdAnuncios(src, arg); yield true; }
			case "permiso", "permisos" -> { cmdPermiso(src, cmd.equals("permisos") ? ("lista " + arg).trim() : arg); yield true; }
			case "saldo", "banco" -> { cmdSaldo(src); yield true; }
			case "precio", "precios" -> { cmdPrecio(src, arg); yield true; }
			case "cambio" -> { cmdCambio(src, arg); yield true; }
			case "contrato", "contratos" -> { cmdContrato(src, arg); yield true; }
			case "fe", "religion", "religión" -> { cmdFe(src); yield true; }
			case "altar" -> { cmdSanctuary(src, "altar", arg.isBlank() ? "lista" : arg); yield true; }
			case "academia" -> { cmdSanctuary(src, "academia", arg.isBlank() ? "lista" : arg); yield true; }
			case "bendicion", "bendición" -> { cmdBendicion(src); yield true; }
			case "pagar" -> { cmdPagar(src, arg); yield true; }
			case "cronica", "crónica" -> { cmdCronica(src, arg); yield true; }
			case "portal" -> { cmdPortal(src, arg); yield true; }
			case "estacion", "estación" -> { cmdEstacion(src, arg); yield true; }
			case "gps" -> { cmdGps(src, arg); yield true; }
			case "fiesta", "festividad" -> { cmdFiesta(src); yield true; }
			case "ofrenda" -> { cmdOffering(src, "fe"); yield true; }
			case "estudio" -> { cmdOffering(src, "razon"); yield true; }
			case "evento", "eventos" -> { cmdEvento(src, arg); yield true; }
			case "temporada" -> { cmdTemporada(src, arg); yield true; }
			case "musica", "música" -> { cmdMusica(src, arg); yield true; }
			case "novedades", "patchnotes" -> { cmdNovedades(src, arg); yield true; }
			case "certificado" -> { cmdCertificado(src, arg); yield true; }
			case "papel" -> { cmdPapel(src, arg); yield true; }
			case "colores" -> { cmdColores(src); yield true; }
			case "ayuda", "fw", "comandos" -> { cmdAyuda(src); yield true; }
			default -> false;
		};
	}

	private void handleMiscolandiaArg(CommandSourceStack src, String arg) {
		if (arg.equalsIgnoreCase("cancelar")) {
			int n = slides.cancelAll();
			reply(src, "Miscolandia", ChatFormatting.YELLOW, n > 0 ? "Presentación cancelada." : "Sin presentación activa.");
			return;
		}
		if (arg.toLowerCase().startsWith("slides ")) {
			if (!isFounderOrConsole(src)) return;
			List<SlidePresenter.Slide> list = SlidePresenter.parseCustom(arg.substring(7).trim());
			if (!list.isEmpty()) {
				slides.startSlides(list);
				reply(src, "Slides", ChatFormatting.GOLD, "Reproduciendo " + list.size() + " pantalla(s).");
				return;
			}
		}
		showOverview(src);
	}

	private void showOverview(CommandSourceStack src) {
		for (Map.Entry<String, String> e : cfg.summaryLines().entrySet()) {
			reply(src, e.getKey(), ChatFormatting.AQUA, e.getValue());
		}
		reply(src, "Estado", ChatFormatting.GOLD, enforcer.statusSummary(src.getServer()) + " · " + events.statusText());
	}

	private void cmdRanking(CommandSourceStack src) {
		JsonObject row = supa.fetchWorld(false);
		if (row == null || !row.has("state")) {
			reply(src, "Ranking", ChatFormatting.RED, "Supabase no disponible.");
			return;
		}
		reply(src, "Ranking", ChatFormatting.GOLD, supa.buildRankingSummary(row.getAsJsonObject("state")));
	}

	private void cmdHitos(CommandSourceStack src) {
		JsonObject row = supa.fetchWorld(false);
		if (row == null || !row.has("state")) {
			reply(src, "Hitos", ChatFormatting.RED, "Supabase no disponible.");
			return;
		}
		List<String> lines = supa.buildHitosPendingLines(row.getAsJsonObject("state"));
		for (int i = 0; i < Math.min(8, lines.size()); i++) {
			reply(src, i == 0 ? "Hitos" : "·", i == 0 ? ChatFormatting.GREEN : ChatFormatting.GRAY, lines.get(i));
		}
	}

	private void cmdObras(CommandSourceStack src) {
		JsonObject row = supa.fetchWorld(false);
		if (row == null || !row.has("state")) {
			reply(src, "Obras", ChatFormatting.RED, "Supabase no disponible.");
			return;
		}
		JsonObject state = row.getAsJsonObject("state");
		JsonArray works = state.has("economy") && state.getAsJsonObject("economy").has("works")
			? state.getAsJsonObject("economy").getAsJsonArray("works") : new JsonArray();
		int aud = 0, pend = 0;
		List<String> pendNames = new ArrayList<>();
		for (JsonElement el : works) {
			if (!el.isJsonObject()) continue;
			JsonObject w = el.getAsJsonObject();
			String st = w.has("status") ? w.get("status").getAsString() : "";
			if ("auditada".equals(st)) aud++;
			else if ("pendiente".equals(st)) {
				pend++;
				if (pendNames.size() < 4 && w.has("name")) pendNames.add(w.get("name").getAsString());
			}
		}
		reply(src, "Obras", ChatFormatting.AQUA, "Auditadas: " + aud + " | Pendientes: " + pend
			+ (pendNames.isEmpty() ? "" : " (" + String.join(", ", pendNames) + ")"));
	}

	private void cmdYo(CommandSourceStack src) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return;
		String nick = sp.getGameProfile().name();
		String role = cfg.roleOf(nick);
		List<CustomsEnforcer.Permit> pList = enforcer.listPermits(nick);
		String permTxt = pList.isEmpty() ? "ninguno" : String.join(", ", pList.stream().map(CustomsEnforcer.Permit::scope).toList());
		reply(src, "Ficha", ChatFormatting.GREEN, nick + " (" + role.toUpperCase() + ") | Permisos activos: " + permTxt);
	}

	private void cmdExpediente(CommandSourceStack src, String target) {
		String who = (target == null || target.isBlank()) && src.getPlayer() != null ? src.getPlayer().getGameProfile().name() : target;
		List<String> list = enforcer.getRecentInfractions(who, 5);
		if (list.isEmpty()) {
			reply(src, "Expediente", ChatFormatting.GREEN, (who == null ? "Global" : who) + ": sin infracciones recientes.");
		} else {
			for (String s : list) reply(src, "Expediente", ChatFormatting.YELLOW, s);
		}
	}

	private void cmdDuel(CommandSourceStack src, String arg) {
		if ("fin".equalsIgnoreCase(arg) || "off".equalsIgnoreCase(arg)) {
			enforcer.closeDuel();
			TextUtil.broadcastBadge(src.getServer(), "Aduana", ChatFormatting.AQUA, "Duelo PvP cerrado. Protección reactivada.", ChatFormatting.WHITE);
			return;
		}
		int mins = parseMinutes(arg, 10, 1, 30);
		enforcer.openDuel(mins);
		TextUtil.broadcastBadge(src.getServer(), "Aduana", ChatFormatting.RED, "⚔ Duelo PvP habilitado por " + mins + " min (usa /duelo fin al terminar).", ChatFormatting.WHITE);
	}

	private void cmdTrade(CommandSourceStack src, String arg) {
		if ("fin".equalsIgnoreCase(arg) || "off".equalsIgnoreCase(arg)) {
			enforcer.closeTrade();
			TextUtil.broadcastBadge(src.getServer(), "Aduana", ChatFormatting.AQUA, "Ventana de trato libre cerrada.", ChatFormatting.WHITE);
			return;
		}
		int mins = parseMinutes(arg, 5, 1, 20);
		enforcer.openTrade(mins);
		TextUtil.broadcastBadge(src.getServer(), "Aduana", ChatFormatting.GREEN, "⚖ Trato libre habilitado por " + mins + " min para entregas.", ChatFormatting.WHITE);
	}

	private void cmdModToggle(CommandSourceStack src, String rawArg) {
		if (!isFounderOrConsole(src)) return;
		String arg = rawArg == null ? "" : rawArg.trim().toLowerCase();
		if (arg.startsWith("modo")) {
			String m = arg.replaceFirst("^modo\\s*", "").trim();
			if (Set.of("suave", "equilibrado", "estricto").contains(m)) {
				cfg.moderationMode = m;
				cfg.save();
				TextUtil.broadcastBadge(src.getServer(), "Aduana", ChatFormatting.GOLD,
					"Modo de moderación cambiado a: " + m.toUpperCase() + ".", ChatFormatting.WHITE);
				return;
			}
			reply(src, "Aduana", ChatFormatting.YELLOW, "Uso: /mod modo suave | equilibrado | estricto (actual: " + cfg.moderationMode + ")");
			return;
		}
		if ("off".equals(arg) || "pausa".equals(arg)) cfg.enforcementEnabled = false;
		else if ("on".equals(arg) || "activo".equals(arg)) cfg.enforcementEnabled = true;
		else {
			reply(src, "Aduana", ChatFormatting.AQUA, "Aduana: " + (cfg.enforcementEnabled ? "ACTIVA" : "PAUSADA") + " · Modo: " + cfg.moderationMode);
			return;
		}
		cfg.save();
		TextUtil.broadcastBadge(src.getServer(), "Aduana", ChatFormatting.AQUA,
			"Vigilancia Fabric " + (cfg.enforcementEnabled ? "ACTIVADA" : "PAUSADA") + " (modo " + cfg.moderationMode + ").", ChatFormatting.WHITE);
	}

	private void cmdAnuncios(CommandSourceStack src, String arg) {
		if (!isFounderOrConsole(src)) return;
		if ("off".equalsIgnoreCase(arg)) cfg.announcementsEnabled = false;
		else if ("on".equalsIgnoreCase(arg)) cfg.announcementsEnabled = true;
		else cfg.announcementsEnabled = !cfg.announcementsEnabled;
		cfg.save();
		TextUtil.broadcastBadge(src.getServer(), "WebSync", ChatFormatting.AQUA,
			"Anuncios Web → Minecraft " + (cfg.announcementsEnabled ? "ACTIVADOS" : "SILENCIADOS") + ".", ChatFormatting.WHITE);
	}

	private void cmdPermiso(CommandSourceStack src, String raw) {
		String[] toks = raw.trim().split("\\s+");
		if (toks.length == 0 || toks[0].isBlank() || toks[0].equalsIgnoreCase("lista")) {
			String filter = toks.length > 1 ? toks[1] : null;
			List<CustomsEnforcer.Permit> list = enforcer.listPermits(filter);
			if (list.isEmpty()) {
				reply(src, "Permisos", ChatFormatting.GRAY, "Sin permisos activos" + (filter != null ? " para " + filter : "") + ".");
			} else {
				for (CustomsEnforcer.Permit p : list) {
					reply(src, "Permiso", ChatFormatting.AQUA, p.target() + " -> " + p.scope() + " (por " + p.granter() + ")");
				}
			}
			return;
		}
		if (!isFounderOrConsole(src)) return;
		String granter = src.getPlayer() != null ? src.getPlayer().getGameProfile().name() : "Consola";
		String sub = toks[0].toLowerCase();
		if (sub.equals("quitar") && toks.length >= 2) {
			boolean ok = enforcer.revokePermit(toks[1], toks.length >= 3 ? toks[2] : "");
			reply(src, "Permiso", ChatFormatting.YELLOW, ok ? "Permiso/prohibición retirado para " + toks[1] : "No tenía permisos activos.");
			return;
		}
		if (sub.equals("prohibir") && toks.length >= 2) {
			String target = toks[1];
			String scope = toks.length >= 3 ? toks[2] : "all";
			int mins = toks.length >= 4 ? parseMinutes(toks[3], 60, 0, 10080) : 60;
			enforcer.addProhibition(granter, target, scope, mins, "");
			TextUtil.broadcastBadge(src.getServer(), "Aduana", ChatFormatting.RED, "Prohibición expresa a " + target + " (" + scope + ", " + mins + "m).", ChatFormatting.WHITE);
			return;
		}
		String target = toks[0];
		String scope = toks.length >= 2 ? toks[1] : "all";
		int mins = toks.length >= 3 ? parseMinutes(toks[2], 30, 0, 10080) : 30;
		enforcer.grantPermit(granter, target, scope, mins, "");
		TextUtil.broadcastBadge(src.getServer(), "Aduana", ChatFormatting.GREEN, "Permiso otorgado a " + target + " (" + scope + ", " + (mins == 0 ? "permanente" : mins + "m") + ").", ChatFormatting.WHITE);
	}

	private void cmdPagar(CommandSourceStack src, String raw) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return;
		String[] p = raw.trim().split("\\s+");
		if (p.length < 2) {
			reply(src, "Banco", ChatFormatting.YELLOW, "Uso: /pagar <jugador/nación> <monto> [DR|CU]");
			return;
		}
		double amt;
		try { amt = Double.parseDouble(p[1].replace(',', '.')); } catch (NumberFormatException e) {
			reply(src, "Banco", ChatFormatting.RED, "Monto inválido: " + p[1]);
			return;
		}
		String res = supa.payCurrency(sp, p[0], amt, p.length >= 3 ? p[2] : "");
		if (res.startsWith("OK:")) {
			TextUtil.broadcastBadge(src.getServer(), "Banco", ChatFormatting.GOLD, sp.getGameProfile().name() + " pagó " + res.substring(3), ChatFormatting.WHITE);
			sp.level().playSound(null, sp.getX(), sp.getY(), sp.getZ(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.3f);
			sp.level().sendParticles(ParticleTypes.WAX_ON, sp.getX(), sp.getY() + 1.0, sp.getZ(), 10, 0.4, 0.5, 0.4, 0.03);
		} else {
			reply(src, "Banco", ChatFormatting.RED, res);
		}
	}

	private void cmdCronica(CommandSourceStack src, String raw) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return;
		String[] p = raw.split("\\s*\\|\\s*", 2);
		if (p.length < 2 || p[0].isBlank() || p[1].isBlank()) {
			reply(src, "Crónica", ChatFormatting.YELLOW, "Uso: /cronica Título | Texto de la crónica...");
			return;
		}
		boolean ok = supa.publishChronicle(sp, p[0].trim(), p[1].trim());
		if (ok) {
			TextUtil.broadcastBadge(src.getServer(), "Archivo", ChatFormatting.LIGHT_PURPLE, sp.getGameProfile().name() + " publicó crónica: \"" + p[0].trim() + "\"", ChatFormatting.WHITE);
		} else {
			reply(src, "Crónica", ChatFormatting.RED, "No se pudo guardar la crónica en Supabase.");
		}
	}

	private void cmdPortal(CommandSourceStack src, String raw) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return;
		String clean = raw.replaceFirst("(?i)^guardar\\s+", "").trim();
		if (clean.isBlank()) {
			reply(src, "Cartógrafo", ChatFormatting.YELLOW, "Uso: /portal guardar <Nombre>");
			return;
		}
		boolean ok = supa.saveGeoPoint(sp, true, clean, "");
		reply(src, "Cartógrafo", ok ? ChatFormatting.DARK_AQUA : ChatFormatting.RED,
			ok ? "Portal \"" + clean + "\" guardado en la web con conversión Overworld↔Nether." : "Error guardando portal.");
	}

	private void cmdEstacion(CommandSourceStack src, String raw) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return;
		String clean = raw.replaceFirst("(?i)^guardar\\s+", "").trim();
		String[] p = clean.split("\\s*\\|\\s*", 2);
		if (p[0].isBlank()) {
			reply(src, "Cartógrafo", ChatFormatting.YELLOW, "Uso: /estacion guardar <Nombre> | [Línea]");
			return;
		}
		boolean ok = supa.saveGeoPoint(sp, false, p[0].trim(), p.length > 1 ? p[1].trim() : "");
		reply(src, "Cartógrafo", ok ? ChatFormatting.DARK_AQUA : ChatFormatting.RED,
			ok ? "Estación \"" + p[0].trim() + "\" registrada en el mapa web." : "Error guardando estación.");
	}

	private void cmdGps(CommandSourceStack src, String destino) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null || destino.isBlank()) {
			reply(src, "GPS", ChatFormatting.YELLOW, "Uso: /gps <nombre de portal, estación u obra>");
			return;
		}
		reply(src, "Cartógrafo", ChatFormatting.DARK_AQUA, supa.gpsLookup(sp, destino));
	}

	private void cmdFiesta(CommandSourceStack src) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) {
			reply(src, "Festividades", ChatFormatting.GOLD, String.valueOf(HolidayCalendar.liveSummary()));
			return;
		}
		HolidayCalendar.handleFiestaCommand(sp, supa);
	}

	private void cmdOffering(CommandSourceStack src, String kind) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return;
		String key = sp.getGameProfile().name().toLowerCase() + "|" + kind;
		Long last = offeringCooldowns.get(key);
		long now = System.currentTimeMillis();
		if (last != null && (now - last) < OFFERING_COOLDOWN_MS) {
			long mins = Math.max(1, (OFFERING_COOLDOWN_MS - (now - last)) / 60_000L);
			reply(src, "Convicción", ChatFormatting.GRAY, "Espera ~" + mins + " min antes de otra entrega ceremonial.");
			return;
		}

		ItemStack held = sp.getMainHandItem();
		String itemId = held.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(held.getItem()).getPath();
		boolean match = "fe".equals(kind) ? SACRED_ITEM_RE.matcher(itemId).find() : STUDY_ITEM_RE.matcher(itemId).find();
		if (!match) {
			reply(src, "fe".equals(kind) ? "Ofrenda" : "Estudio", ChatFormatting.YELLOW,
				"fe".equals(kind)
					? "Sostén 1 vela, flor, amatista, lapislázuli, cuarzo, oro, esmeralda, diamante o farol."
					: "Sostén 1 libro, pluma, papel, brújula, mapa, catalejo, reloj o tinta.");
			return;
		}

		JsonObject row = supa.fetchWorld(false);
		JsonObject state = row != null && row.has("state") ? row.getAsJsonObject("state") : new JsonObject();
		String pid = supa.resolvePlayerPid(sp.getGameProfile().name(), state);
		if (pid == null) {
			reply(src, "Convicción", ChatFormatting.YELLOW, "Regístrate primero en la web (Soy / Invitados).");
			return;
		}

		ReligionService.Sanctuary sct = religion.findNearbyMatching(sp, "fe".equals(kind) ? "altar" : "academia");
		held.shrink(1);
		offeringCooldowns.put(key, now);
		int countParticles = sct != null ? 36 : 18;
		sp.level().sendParticles("fe".equals(kind) ? ParticleTypes.ENCHANT : ParticleTypes.END_ROD,
			sp.getX(), sp.getY() + 1.2, sp.getZ(), countParticles, 0.6, 0.7, 0.6, 0.07);
		if (sct != null) {
			sp.level().playSound(null, sp.getX(), sp.getY(), sp.getZ(), SoundEvents.BELL_BLOCK, SoundSource.AMBIENT, 0.9f, 1.2f);
			sp.addEffect(new MobEffectInstance(MobEffects.LUCK, 120 * 20, 0, false, true));
		}

		boolean ok = supa.mutateWorld(draft -> {
			JsonObject dev = draft.has("devotion") && draft.get("devotion").isJsonObject() ? draft.getAsJsonObject("devotion") : new JsonObject();
			JsonObject node = dev.has(pid) && dev.get(pid).isJsonObject() ? dev.getAsJsonObject(pid) : new JsonObject();
			String field = "fe".equals(kind) ? "offerings" : "studies";
			int prev = node.has(field) ? node.get(field).getAsInt() : 0;
			node.addProperty(field, prev + 1);
			dev.add(pid, node);
			draft.add("devotion", dev);
			return draft;
		}, sp.getGameProfile().name() + " (!" + ("fe".equals(kind) ? "ofrenda" : "estudio") + ")");

		String sctNote = sct != null ? (" en " + sct.name() + " (+Suerte 2m)") : "";
		if ("fe".equals(kind)) {
			TextUtil.broadcastBadge(src.getServer(), "Altar", ChatFormatting.LIGHT_PURPLE,
				sp.getGameProfile().name() + " depositó una ofrenda (" + itemId + ")" + sctNote + (ok ? " · registrado en web." : "."), ChatFormatting.WHITE);
		} else {
			TextUtil.broadcastBadge(src.getServer(), "Academia", ChatFormatting.AQUA,
				sp.getGameProfile().name() + " registró un aporte de estudio (" + itemId + ")" + sctNote + (ok ? " · registrado en web." : "."), ChatFormatting.WHITE);
		}
	}

	private void cmdEvento(CommandSourceStack src, String raw) {
		String[] p = raw.trim().isBlank() ? new String[0] : raw.trim().split("\\s+");
		if (p.length == 0) {
			reply(src, "Eventos", ChatFormatting.GOLD, events.statusText());
			return;
		}
		String sub = p[0].toLowerCase();
		if (sub.equals("lista")) {
			cmdEventoLista(src, p.length >= 2 ? p[1] : "todos");
			return;
		}
		if (!isFounderOrConsole(src)) return;
		if (sub.equals("on") || sub.equals("off")) {
			cmdEventoToggle(src, sub.equals("on"));
			return;
		}
		if (sub.equals("musica") || sub.equals("música")) {
			cmdEventoMusica(src, p.length >= 2 ? p[1] : "");
			return;
		}
		if (sub.equals("detener") || sub.equals("stop") || sub.equals("fin")) {
			boolean stopped = events.stopActiveEvent(true);
			reply(src, "Eventos", ChatFormatting.YELLOW, stopped ? "Evento detenido y entidades limpiadas." : "No había evento activo.");
			return;
		}
		if (sub.equals("aleatorio") || sub.equals("random")) {
			reply(src, "Eventos", ChatFormatting.GOLD, events.startRandomEvent());
			return;
		}
		if (sub.equals("config")) {
			cmdEventoConfig(src, p.length >= 2 ? raw.trim().substring(6).trim() : "");
			return;
		}
		String targetId = sub.equals("lanzar") && p.length >= 2 ? p[1] : sub;
		reply(src, "Eventos", ChatFormatting.GOLD, events.startEventById(targetId));
	}

	private void cmdEventoToggle(CommandSourceStack src, boolean enabled) {
		if (!isFounderOrConsole(src)) return;
		cfg.eventsEnabled = enabled;
		cfg.save();
		TextUtil.broadcastBadge(src.getServer(), "Eventos", ChatFormatting.GOLD,
			"Eventos espontáneos: " + (cfg.eventsEnabled ? "ACTIVOS" : "PAUSADOS"), ChatFormatting.WHITE);
	}

	private void cmdEventoMusica(CommandSourceStack src, String arg) {
		if (!isFounderOrConsole(src)) return;
		if ("off".equalsIgnoreCase(arg)) cfg.eventMusicEnabled = false;
		else if ("on".equalsIgnoreCase(arg)) cfg.eventMusicEnabled = true;
		else cfg.eventMusicEnabled = !cfg.eventMusicEnabled;
		cfg.save();
		if (!cfg.eventMusicEnabled) {
			events.soundChoreographer().stopAll(src.getServer());
		}
		TextUtil.broadcastBadge(src.getServer(), "Música", ChatFormatting.GOLD,
			"Música instrumental de temporada/eventos: " + (cfg.eventMusicEnabled ? "ACTIVA" : "SILENCIADA"), ChatFormatting.WHITE);
	}

	private void cmdMusica(CommandSourceStack src, String rawArg) {
		String arg = rawArg == null ? "" : rawArg.trim().toLowerCase();
		if (arg.isBlank()) {
			reply(src, "Música", ChatFormatting.GOLD, events.soundChoreographer().currentStatus()
				+ " · Pistas: " + String.join(", ", SoundChoreographer.allTrackIds()));
			return;
		}
		if (!isFounderOrConsole(src)) return;
		if ("on".equals(arg) || "off".equals(arg)) {
			cmdEventoMusica(src, arg);
			return;
		}
		if ("stop".equals(arg) || "detener".equals(arg)) {
			events.soundChoreographer().stopAll(src.getServer());
			reply(src, "Música", ChatFormatting.YELLOW, "Música detenida en el servidor.");
			return;
		}
		if ("siguiente".equals(arg) || "next".equals(arg)) {
			reply(src, "Música", ChatFormatting.GOLD, events.soundChoreographer().skipNext(src.getServer()));
			return;
		}
		reply(src, "Música", ChatFormatting.GOLD, events.soundChoreographer().playSpecific(src.getServer(), arg));
	}

	private void cmdEventoConfig(CommandSourceStack src, String args) {
		if (!isFounderOrConsole(src)) return;
		String[] p = args == null || args.trim().isBlank() ? new String[0] : args.trim().split("\\s+");
		if (p.length == 0) {
			reply(src, "Eventos", ChatFormatting.YELLOW, "Uso: /evento config <prob_pct> [franja_min] [pausa_min]");
			return;
		}
		int prob = parseMinutes(p[0], cfg.eventChancePct, 0, 100);
		int slot = p.length >= 2 ? parseMinutes(p[1], cfg.eventSlotMinutes, 5, 240) : -1;
		int gap = p.length >= 3 ? parseMinutes(p[2], cfg.eventMinGapMinutes, 5, 360) : -1;
		events.updateScheduleConfig(prob, slot, gap);
		reply(src, "Eventos", ChatFormatting.GREEN,
			"Configurado: prob=" + cfg.eventChancePct + "% · franja=" + cfg.eventSlotMinutes + "m · pausa=" + cfg.eventMinGapMinutes + "m.");
	}

	private void cmdEventoLista(CommandSourceStack src, String filterRaw) {
		String filter = filterRaw == null || filterRaw.isBlank() ? "todos" : filterRaw.toLowerCase();
		List<EventEngine.EventDef> list = EventEngine.byCategory(filter);
		if (list.isEmpty()) {
			reply(src, "Eventos", ChatFormatting.YELLOW, "Categorías: todos | era1 | era2 | combate | cosmos | mundo | festivos");
			return;
		}
		reply(src, "Catálogo (" + filter + ")", ChatFormatting.GOLD,
			list.size() + " evento(s) · Usa /evento lista <era1|era2|combate|cosmos|mundo|festivos>");

		ServerPlayer sp = src.getPlayer();
		boolean canLaunch = sp != null && cfg.isFounder(sp.getGameProfile().name());
		if (sp == null || !canLaunch) {
			for (String cat : List.of("combate", "cosmos", "mundo", "festivos")) {
				List<EventEngine.EventDef> subList = list.stream().filter(e -> e.category().equals(cat)).toList();
				if (subList.isEmpty()) continue;
				String joined = String.join(", ", subList.stream()
					.map(e -> e.id() + ("manual".equals(e.phase()) ? "[M]" : "[E" + e.minEra() + "]"))
					.toList());
				reply(src, cat.toUpperCase() + " (" + subList.size() + ")", ChatFormatting.AQUA, joined);
			}
			return;
		}

		for (String cat : List.of("combate", "cosmos", "mundo", "festivos")) {
			List<EventEngine.EventDef> subList = list.stream().filter(e -> e.category().equals(cat)).toList();
			if (subList.isEmpty()) continue;
			MutableComponent line = Component.empty()
				.append(TextUtil.badge(cat.toUpperCase() + " (" + subList.size() + ")", ChatFormatting.AQUA));
			int inLine = 0;
			for (EventEngine.EventDef e : subList) {
				if (inLine > 0) line.append(Component.literal(" "));
				String tag = "manual".equals(e.phase()) ? "M" : "E" + e.minEra();
				line.append(TextUtil.clickableButton("▶ " + e.id() + "(" + tag + ")", e.textColor(),
					"/evento lanzar " + e.id(),
					e.name() + " · " + e.durationMin() + "m · Clic para lanzar"));
				inLine++;
				if (inLine >= 4) {
					sp.sendSystemMessage(line);
					line = Component.empty().append(TextUtil.badge("·", ChatFormatting.DARK_GRAY));
					inLine = 0;
				}
			}
			if (inLine > 0) sp.sendSystemMessage(line);
		}
	}

	private void cmdTemporada(CommandSourceStack src, String rawMode) {
		String m = rawMode == null ? "" : rawMode.trim().toLowerCase();
		if (m.isBlank()) {
			String cur = (!cfg.holidayAtmosphereEnabled || cfg.activeSeason == null || "off".equalsIgnoreCase(cfg.activeSeason))
				? "OFF (desactivada)"
				: cfg.activeSeason.toUpperCase();
			reply(src, "Temporada", ChatFormatting.GOLD,
				"Estado actual: " + cur + " · Nieve temporal: " + events.snowManager().trackedCount() + " bloques · Modos: /temporada <diciembre|navidad|velitas|halloween|amor_amistad|derretir|off>");
			return;
		}
		if (!isFounderOrConsole(src)) return;
		if ("derretir".equals(m)) {
			int n = events.snowManager().trackedCount();
			events.snowManager().startMelting();
			reply(src, "Temporada", ChatFormatting.AQUA, "Derritiendo gradualmente " + n + " capas temporales de nieve...");
			return;
		}
		if (!Set.of("diciembre", "navidad", "velitas", "halloween", "amor_amistad", "off").contains(m)) {
			reply(src, "Temporada", ChatFormatting.YELLOW, "Modo inválido. Usa: diciembre | navidad | velitas | halloween | amor_amistad | derretir | off");
			return;
		}
		cfg.activeSeason = m;
		cfg.holidayAtmosphereEnabled = !"off".equals(m);
		cfg.save();

		if ("off".equals(m)) {
			events.snowManager().startMelting();
			events.soundChoreographer().stopAll(src.getServer());
			TextUtil.broadcastBadge(src.getServer(), "Temporada", ChatFormatting.GRAY, "Ambiente estacional desactivado (la nieve temporal se irá derritiendo).", ChatFormatting.WHITE);
			return;
		}
		if ("diciembre".equals(m) || "navidad".equals(m)) {
			events.snowManager().burstNow(src.getServer(), 220, 28);
			TextUtil.broadcastTitle(src.getServer(), "✦ ¡LLEGÓ DICIEMBRE A MISCOLANDIA! ✦", ChatFormatting.GOLD,
				"Nevada intensa, nieve en el suelo y música navideña activadas", ChatFormatting.AQUA, 15, 80, 20);
			SoundChoreographer.ringRealChurchBells(src.getServer());
			TextUtil.spawnCelebrationFireworks(src.getServer(), 3, new int[]{0xE53935, 0x2E7D32, 0xFFD700, 0xFFFFFF});
		}
		TextUtil.broadcastBadge(src.getServer(), "Temporada", ChatFormatting.GOLD,
			"Ambiente estacional activado: " + m.toUpperCase() + ".", ChatFormatting.WHITE);
	}

	private void cmdNovedades(CommandSourceStack src, String arg) {
		if ("show".equalsIgnoreCase(arg) || "mostrar".equalsIgnoreCase(arg)) {
			if (!isFounderOrConsole(src)) return;
			slides.startSlides(SlidePresenter.PATCH_NOTES_V3);
			reply(src, "Novedades", ChatFormatting.GOLD, "Iniciando presentación v3.2 (6 pantallas) en el servidor.");
			return;
		}
		reply(src, "Novedades", ChatFormatting.GOLD, "Miscolandia v3.3 (Fabric 26.4 Oficial): 48 Eventos 3D (Papá Noel volando, árbol 3D, nieve real reversible), Música Instrumental por Resource Pack (/musica), Distant Horizons 256 chunks.");
		reply(src, "Presentar", ChatFormatting.AQUA, "Fundadores: usa /novedades show o !novedades show para lanzarlo en pantalla.");
	}

	private void cmdSaldo(CommandSourceStack src) {
		JsonObject row = supa.fetchWorld(false);
		if (row == null || !row.has("state")) {
			reply(src, "Banco", ChatFormatting.RED, "Supabase no disponible.");
			return;
		}
		String who = src.getPlayer() != null ? src.getPlayer().getGameProfile().name() : "";
		List<String> lines = economy.buildBalanceLines(row.getAsJsonObject("state"), who);
		for (int i = 0; i < lines.size(); i++) {
			reply(src, i == 0 ? "Banco" : "·", i == 0 ? ChatFormatting.GOLD : ChatFormatting.WHITE, lines.get(i));
		}
	}

	private void cmdPrecio(CommandSourceStack src, String query) {
		JsonObject row = supa.fetchWorld(false);
		if (row == null || !row.has("state")) {
			reply(src, "Precios", ChatFormatting.RED, "Supabase no disponible.");
			return;
		}
		List<String> hits = economy.searchPrices(row.getAsJsonObject("state"), query);
		if (hits.isEmpty()) {
			reply(src, "Precios", ChatFormatting.YELLOW, "No hay precios coincidentes para \"" + query + "\".");
			return;
		}
		for (String h : hits) reply(src, "Precio", ChatFormatting.AQUA, h);
	}

	private void cmdCambio(CommandSourceStack src, String raw) {
		JsonObject row = supa.fetchWorld(false);
		if (row == null || !row.has("state")) {
			reply(src, "Cambio", ChatFormatting.RED, "Supabase no disponible.");
			return;
		}
		String[] p = raw.trim().split("\\s+");
		if (p.length == 0 || p[0].isBlank()) {
			reply(src, "Cambio", ChatFormatting.YELLOW, "Uso: /cambio <monto> [DR|CU]");
			return;
		}
		double amt;
		try { amt = Double.parseDouble(p[0].replace(',', '.')); } catch (NumberFormatException e) {
			reply(src, "Cambio", ChatFormatting.RED, "Monto inválido: " + p[0]);
			return;
		}
		reply(src, "Cambio", ChatFormatting.GOLD, economy.convertQuote(row.getAsJsonObject("state"), amt, p.length > 1 ? p[1] : ""));
	}

	private void cmdContrato(CommandSourceStack src, String raw) {
		JsonObject row = supa.fetchWorld(false);
		if (row == null || !row.has("state")) {
			reply(src, "Encargos", ChatFormatting.RED, "Supabase no disponible.");
			return;
		}
		String[] p = raw.trim().isBlank() ? new String[0] : raw.trim().split("\\s+");
		if (p.length == 0) {
			List<String> list = economy.listContracts(row.getAsJsonObject("state"));
			if (list.isEmpty()) reply(src, "Encargos", ChatFormatting.GRAY, "No hay encargos publicados en la web.");
			else for (int i = 0; i < Math.min(6, list.size()); i++) reply(src, "Encargo", ChatFormatting.GOLD, list.get(i));
			return;
		}
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return;
		if (p.length < 2) {
			reply(src, "Encargos", ChatFormatting.YELLOW, "Uso: /contrato [aceptar|entregar|pagar] <número>");
			return;
		}
		int n;
		try { n = Integer.parseInt(p[1]); } catch (NumberFormatException e) {
			reply(src, "Encargos", ChatFormatting.RED, "Número inválido: " + p[1]);
			return;
		}
		String res = economy.handleContractAction(sp, p[0].toLowerCase(), n);
		if (res.startsWith("OK:")) {
			TextUtil.broadcastBadge(src.getServer(), "Encargos", ChatFormatting.GREEN, sp.getGameProfile().name() + ": " + res.substring(3), ChatFormatting.WHITE);
			sp.level().playSound(null, sp.getX(), sp.getY(), sp.getZ(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.9f, 1.25f);
		} else {
			reply(src, "Encargos", ChatFormatting.RED, res);
		}
	}

	private void cmdFe(CommandSourceStack src) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return;
		JsonObject row = supa.fetchWorld(false);
		JsonObject state = row != null && row.has("state") ? row.getAsJsonObject("state") : new JsonObject();
		ReligionService.DevotionView dv = religion.getPlayerDevotion(state, sp);
		reply(src, dv.title(), "razon".equals(dv.path()) ? ChatFormatting.AQUA : ChatFormatting.LIGHT_PURPLE,
			"Camino: " + (dv.path() == null ? "Sin definir (escribe en web → Lore → Religiones y fe)" : dv.path().toUpperCase())
				+ " · Hitos: " + dv.level() + "/" + dv.total()
				+ " · Ofrendas: " + dv.offerings() + " · Estudios: " + dv.studies()
				+ (dv.deities().isBlank() ? "" : " · Deidad(es): " + dv.deities()));
		List<ReligionService.Sanctuary> list = religion.listSanctuaries("");
		if (!list.isEmpty()) {
			reply(src, "Santuarios", ChatFormatting.GOLD, list.stream().map(s -> s.name() + " (" + s.x() + "," + s.y() + "," + s.z() + ")").reduce((a, b) -> a + " · " + b).orElse(""));
		}
	}

	private void cmdSanctuary(CommandSourceStack src, String kind, String raw) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return;
		String[] p = raw.trim().split("\\s+", 2);
		String sub = p[0].toLowerCase();
		if (sub.equals("consagrar") || sub.equals("crear")) {
			JsonObject row = supa.fetchWorld(false);
			JsonObject state = row != null && row.has("state") ? row.getAsJsonObject("state") : new JsonObject();
			String created = religion.consecrateHere(sp, kind, p.length > 1 ? p[1] : "", state);
			TextUtil.broadcastBadge(src.getServer(), "altar".equals(kind) ? "Altar" : "Academia",
				"altar".equals(kind) ? ChatFormatting.LIGHT_PURPLE : ChatFormatting.AQUA,
				sp.getGameProfile().name() + " consagró " + created, ChatFormatting.WHITE);
			return;
		}
		if (sub.equals("quitar") || sub.equals("borrar")) {
			boolean removed = religion.removeNearestOwned(sp, kind);
			reply(src, "Santuario", removed ? ChatFormatting.YELLOW : ChatFormatting.RED,
				removed ? "Santuario cercano retirado." : "No tienes santuarios propios cerca (<12 bloques).");
			return;
		}
		List<ReligionService.Sanctuary> list = religion.listSanctuaries(kind);
		if (list.isEmpty()) {
			reply(src, "Santuario", ChatFormatting.GRAY, "Sin registros aún. Usa /" + kind + " consagrar <Nombre>");
			return;
		}
		for (ReligionService.Sanctuary s : list) {
			reply(src, "altar".equals(kind) ? "Altar" : "Academia", ChatFormatting.AQUA,
				s.name() + " (" + s.creedLabel() + ") -> X " + s.x() + ", Y " + s.y() + ", Z " + s.z() + " (" + s.dimension() + ")");
		}
	}

	private void cmdBendicion(CommandSourceStack src) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return;
		JsonObject row = supa.fetchWorld(false);
		JsonObject state = row != null && row.has("state") ? row.getAsJsonObject("state") : new JsonObject();
		String res = religion.castBlessing(sp, state);
		if (res.startsWith("OK:")) {
			TextUtil.broadcastBadge(src.getServer(), res.substring(3), ChatFormatting.LIGHT_PURPLE,
				sp.getGameProfile().name() + " invocó una bendición ceremonial (+Suerte y Visión Nocturna 2m).", ChatFormatting.WHITE);
		} else {
			reply(src, "Bendición", ChatFormatting.YELLOW, res);
		}
	}

	private void cmdCertificado(CommandSourceStack src, String args) {
		ServerPlayer sp = src.getPlayer();
		if (sp != null) ScribeService.issueCertificate(sp, cfg, args);
	}

	private void cmdPapel(CommandSourceStack src, String args) {
		ServerPlayer sp = src.getPlayer();
		if (sp != null) ScribeService.issueStampedPaper(sp, cfg, args);
	}

	private void cmdColores(CommandSourceStack src) {
		reply(src, "Colores", ChatFormatting.GOLD, "&0-&9 &a-&f &lNegrita &oCursiva &nSubrayado &#RRGGBB (Hex) · || separa páginas.");
	}

	private void cmdAyuda(CommandSourceStack src) {
		reply(src, "Miscolandia Fabric", ChatFormatting.AQUA, "Comandos (/ o !): ranking, hitos, obras, saldo, precio, cambio, contrato, pagar, fe, altar, academia, bendicion, duelo, trato, permiso, mod, anuncios, cronica, portal, estacion, gps, ofrenda, estudio, fiesta, evento, temporada, musica, novedades, certificado, papel.");
		reply(src, "NPCs IA (si bot activo)", ChatFormatting.GOLD, "Habla en chat: Juez, Fiscal, Arquitecto, Banquero, Archivista, Cartógrafo, Consejero/Filósofo/Guía/Sacerdote, Pregonero.");
	}

	private boolean isFounderOrConsole(CommandSourceStack src) {
		ServerPlayer sp = src.getPlayer();
		if (sp == null) return true;
		if (cfg.isFounder(sp.getGameProfile().name())) return true;
		reply(src, "Permiso", ChatFormatting.RED, "Solo los fundadores (MythStorm / Scadrial0523) o consola pueden usar esto.");
		return false;
	}

	private static com.mojang.brigadier.suggestion.SuggestionProvider<CommandSourceStack> suggestWords(List<String> words) {
		return SuggestionProviders.serverOnly((srv, ctx, b) -> {
			String rem = b.getRemainingLowerCase();
			for (String w : words) {
				if (w.toLowerCase().startsWith(rem)) b.suggest(w);
			}
			return b.buildFuture();
		});
	}

	private static int parseMinutes(String raw, int def, int min, int max) {
		try {
			int n = Integer.parseInt(raw.replaceAll("[^0-9]", ""));
			return Math.max(min, Math.min(max, n));
		} catch (Exception e) {
			return def;
		}
	}

	private static void reply(CommandSourceStack src, String badge, ChatFormatting color, String text) {
		ServerPlayer sp = src.getPlayer();
		if (sp != null) {
			TextUtil.sendBadge(sp, badge, color, text, ChatFormatting.WHITE);
		} else {
			src.sendSuccess(() -> net.minecraft.network.chat.Component.literal("[" + badge + "] " + text), false);
		}
	}
}
