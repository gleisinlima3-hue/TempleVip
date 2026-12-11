package br.templevip;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.event.EventSubscription;
import net.luckperms.api.event.node.NodeAddEvent;
import net.luckperms.api.event.user.UserDataRecalculateEvent;
import net.luckperms.api.model.data.TemporaryNodeMergeStrategy;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.model.user.User;
import net.luckperms.api.model.user.UserManager;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.InheritanceNode;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.SoundCategory;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * TempleVIP 2.0.0
 * - /vip e /rank (somente OP) que aplicam grupos no LuckPerms
 * - Celebracao (titulo, fogos, musica, anuncio global) quando alguem ganha um VIP
 * - Tags quadradas pixeladas em cima da cabeca, lidas dos grupos do LuckPerms
 */
public final class TempleVIP extends JavaPlugin {

    public static final MiniMessage MM = MiniMessage.miniMessage();

    private LuckPerms lp;
    private final Map<String, GroupDef> grupos = new LinkedHashMap<>();
    private FileConfiguration dados;
    private File arquivoDados;
    private final List<EventSubscription<?>> subs = new ArrayList<>();
    private LpService lpService;
    private Celebration celebration;
    private TagManager tagManager;
    private NamespacedKey fogoKey;
    private Expansao expansao;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        arquivoDados = new File(getDataFolder(), "dados.yml");
        if (!arquivoDados.exists()) { try { getDataFolder().mkdirs(); arquivoDados.createNewFile(); } catch (IOException e) { throw new IllegalStateException(e); } }
        dados = YamlConfiguration.loadConfiguration(arquivoDados);

        RegisteredServiceProvider<LuckPerms> rsp = getServer().getServicesManager().getRegistration(LuckPerms.class);
        if (rsp == null) {
            getLogger().severe("LuckPerms nao encontrado! Desativando o TempleVIP.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        lp = rsp.getProvider();
        fogoKey = new NamespacedKey(this, "fogo_festa");

        carregarGrupos();

        lpService = new LpService(this, lp);
        celebration = new Celebration(this);
        tagManager = new TagManager(this, lp);

        Comandos vip = new Comandos(this, GroupDef.Tipo.VIP);
        Comandos rank = new Comandos(this, GroupDef.Tipo.RANK);
        getCommand("vip").setExecutor(vip);
        getCommand("vip").setTabCompleter(vip);
        getCommand("rank").setExecutor(rank);
        getCommand("rank").setTabCompleter(rank);

        TempleCmd principal = new TempleCmd(this);
        getCommand("templevip").setExecutor(principal);
        getCommand("templevip").setTabCompleter(principal);

        getServer().getPluginManager().registerEvents(new Eventos(this), this);
        registrarLuckPerms();
        tagManager.iniciar();

        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            expansao = new Expansao(this);
            expansao.register();
            getLogger().info("PlaceholderAPI encontrado: %templevip_rank%, %templevip_vip%, %templevip_chat% e %templevip_both% registrados.");
        }

        getLogger().info("TempleVIP ativado com " + grupos.size() + " grupos configurados.");
    }

    @Override
    public void onDisable() {
        if (expansao != null) {
            try {
                expansao.unregister();
            } catch (Exception ignored) {
            }
            expansao = null;
        }
        for (EventSubscription<?> s : subs) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
        subs.clear();
        if (tagManager != null) {
            tagManager.parar();
            tagManager.removerTodos();
        }
    }

    /** Le os grupos do config.yml. */
    void carregarGrupos() {
        grupos.clear();
        ConfigurationSection s = getConfig().getConfigurationSection("grupos");
        if (s == null) {
            return;
        }
        for (String id : s.getKeys(false)) {
            ConfigurationSection g = s.getConfigurationSection(id);
            if (g == null) {
                continue;
            }
            GroupDef.Tipo tipo = "rank".equalsIgnoreCase(g.getString("tipo", "vip")) ? GroupDef.Tipo.RANK : GroupDef.Tipo.VIP;
            String nome = g.getString("nome", id.toUpperCase(Locale.ROOT));
            String fundo = g.getString("tag.cor-fundo", "#555555");
            List<String> fogos = g.getStringList("fogos");
            GroupDef def = new GroupDef(
                    id.toLowerCase(Locale.ROOT),
                    tipo,
                    nome,
                    g.getInt("prioridade", 0),
                    g.getString("tag.texto", nome),
                    g.getString("tag.cor-texto", "#FFFFFF"),
                    fundo,
                    g.getBoolean("tag.negrito", true),
                    g.getBoolean("tag.sombra", true),
                    g.getString("cor", fundo),
                    fogos,
                    g.getString("tag.glifo", ""),
                    g.getStringList("nome-gradiente"));
            grupos.put(def.id(), def);
        }
    }

    void recarregar() {
        reloadConfig();
        carregarGrupos();
        tagManager.iniciar();
    }

    /** Eventos do LuckPerms: celebracao ao ganhar VIP e atualizacao das tags. */
    private void registrarLuckPerms() {
        subs.add(lp.getEventBus().subscribe(this, NodeAddEvent.class, e -> {
            if (!e.isUser()) {
                return;
            }
            if (!(e.getNode() instanceof InheritanceNode in)) {
                return;
            }
            GroupDef g = grupo(in.getGroupName());
            if (g == null || g.tipo() != GroupDef.Tipo.VIP) {
                return;
            }
            if (!(e.getTarget() instanceof User u)) {
                return;
            }
            UUID id = u.getUniqueId();
            if (!in.hasExpiry()) {
                lpService.limparVipsInferiores(id, g);
            }
            Bukkit.getScheduler().runTask(this, () -> {
                Player p = Bukkit.getPlayer(id);
                if (p != null && p.isOnline()) {
                    celebration.celebrar(p, g);
                }
            });
        }));

        subs.add(lp.getEventBus().subscribe(this, UserDataRecalculateEvent.class, e -> {
            UUID id = e.getUser().getUniqueId();
            Bukkit.getScheduler().runTask(this, () -> {
                Player p = Bukkit.getPlayer(id);
                if (p != null && p.isOnline()) {
                    tagManager.revisar(p);
                }
            });
        }));
    }

    GroupDef grupo(String nome) {
        if (nome == null) {
            return null;
        }
        String k = nome.toLowerCase(Locale.ROOT);
        GroupDef g = grupos.get(k);
        if (g == null) {
            g = grupos.get("vip_" + k);
        }
        return g;
    }


    GroupDef vipPersonalizado(Player p) {
        if (dados == null) return null;
        String base = "jogadores." + p.getUniqueId();
        String id = dados.getString(base + ".tag", "");
        if (id.isBlank()) return null;
        long expira = dados.getLong(base + ".expira", 0L);
        if (expira > 0 && System.currentTimeMillis() >= expira) {
            dados.set(base, null); salvarDados(); return null;
        }
        GroupDef g = grupos.get(id.toLowerCase(Locale.ROOT));
        return g != null && !getConfig().getBoolean("grupos." + g.id() + ".luckperms", true) ? g : null;
    }

    void definirVipPersonalizado(Player p, GroupDef g, Duration duracao) {
        String base = "jogadores." + p.getUniqueId();
        dados.set(base + ".tag", g.id());
        dados.set(base + ".expira", duracao == null ? 0L : System.currentTimeMillis() + duracao.toMillis());
        salvarDados(); tagManager.revisar(p); celebration.celebrar(p, g);
    }

    void removerVipPersonalizado(Player p, GroupDef g) {
        String base = "jogadores." + p.getUniqueId();
        if (dados.getString(base + ".tag", "").equalsIgnoreCase(g.id())) {
            dados.set(base, null); salvarDados(); tagManager.revisar(p);
        }
    }

    private void salvarDados() {
        try { dados.save(arquivoDados); } catch (IOException e) { getLogger().warning("Falha ao salvar dados.yml: " + e.getMessage()); }
    }

    Map<String, GroupDef> grupos() {
        return grupos;
    }

    LpService lpService() {
        return lpService;
    }

    Celebration celebration() {
        return celebration;
    }

    TagManager tags() {
        return tagManager;
    }

    NamespacedKey fogoKey() {
        return fogoKey;
    }

    Component msg(String chave, TagResolver... r) {
        String s = getConfig().getString("mensagens." + chave, "<red>Mensagem ausente: " + chave + "</red>");
        return MM.deserialize(s, r);
    }
}

/** Definicao de um grupo (rank ou vip) lida do config.yml. */
record GroupDef(String id, Tipo tipo, String nome, int prioridade, String tagTexto, String corTexto,
                String corFundo, boolean negrito, boolean sombra, String cor, List<String> fogos, String glifo,
                List<String> gradiente) {
    enum Tipo { RANK, VIP }

    Component nomeColorido() {
        return Component.text(nome).color(U.tc(cor)).decoration(TextDecoration.BOLD, true);
    }
}

final class U {
    private U() {
    }

    static TextColor tc(String hex) {
        TextColor c = TextColor.fromHexString(hex == null ? "#FFFFFF" : hex);
        return c == null ? NamedTextColor.WHITE : c;
    }

    static Color bk(String hex) {
        TextColor c = tc(hex);
        return Color.fromRGB(c.red(), c.green(), c.blue());
    }

    /** Mistura a cor a com a cor b (r = 0 a 1) e devolve #RRGGBB. */
    static String misturar(String a, String b, double r) {
        TextColor x = tc(a);
        TextColor y = tc(b);
        int rr = (int) Math.round(x.red() + (y.red() - x.red()) * r);
        int gg = (int) Math.round(x.green() + (y.green() - x.green()) * r);
        int bb = (int) Math.round(x.blue() + (y.blue() - x.blue()) * r);
        return String.format("#%02X%02X%02X", rr, gg, bb);
    }

    static float num(String[] x, int i, float padrao) {
        if (x.length <= i) {
            return padrao;
        }
        try {
            return Float.parseFloat(x[i].trim());
        } catch (NumberFormatException e) {
            return padrao;
        }
    }
}

/** Converte 30s, 10m, 12h, 30d, 2w, 1mo e combinacoes (1d12h). */
final class Tempo {
    private static final Pattern P = Pattern.compile("(\\d+)(mo|s|m|h|d|w)");

    private Tempo() {
    }

    static Duration parse(String texto) {
        if (texto == null) {
            return null;
        }
        String s = texto.toLowerCase(Locale.ROOT).trim();
        Matcher m = P.matcher(s);
        long seg = 0;
        int pos = 0;
        try {
            while (m.find()) {
                if (m.start() != pos) {
                    return null;
                }
                pos = m.end();
                long n = Long.parseLong(m.group(1));
                switch (m.group(2)) {
                    case "s" -> seg += n;
                    case "m" -> seg += n * 60;
                    case "h" -> seg += n * 3600;
                    case "d" -> seg += n * 86400;
                    case "w" -> seg += n * 604800;
                    case "mo" -> seg += n * 2592000;
                    default -> {
                        return null;
                    }
                }
            }
        } catch (NumberFormatException e) {
            return null;
        }
        if (pos != s.length() || seg <= 0) {
            return null;
        }
        return Duration.ofSeconds(seg);
    }

    static String formatar(Duration d) {
        long t = d.getSeconds();
        StringBuilder sb = new StringBuilder();
        long dias = t / 86400;
        t %= 86400;
        long h = t / 3600;
        t %= 3600;
        long min = t / 60;
        long s = t % 60;
        if (dias > 0) {
            sb.append(dias).append("d ");
        }
        if (h > 0) {
            sb.append(h).append("h ");
        }
        if (min > 0) {
            sb.append(min).append("min ");
        }
        if (s > 0 || sb.length() == 0) {
            sb.append(s).append("s");
        }
        return sb.toString().trim();
    }
}

/** Aplica e remove grupos usando a API do LuckPerms (equivale aos /lp user ... parent ...). */
final class LpService {
    private final TempleVIP plugin;
    private final LuckPerms lp;

    LpService(TempleVIP plugin, LuckPerms lp) {
        this.plugin = plugin;
        this.lp = lp;
    }

    /** Retorna null em caso de sucesso, ou a chave da mensagem de erro. */
    CompletableFuture<String> dar(String nome, GroupDef g, Duration dur) {
        if (lp.getGroupManager().getGroup(g.id()) == null) {
            return CompletableFuture.completedFuture("grupo-inexistente-lp");
        }
        UserManager um = lp.getUserManager();
        return um.lookupUniqueId(nome).thenCompose(uuid -> {
            if (uuid == null) {
                return CompletableFuture.completedFuture("jogador-nao-encontrado");
            }
            return um.modifyUser(uuid, user -> aplicar(user, g, dur)).thenApply(v -> (String) null);
        });
    }

    CompletableFuture<String> remover(String nome, GroupDef g) {
        UserManager um = lp.getUserManager();
        return um.lookupUniqueId(nome).thenCompose(uuid -> {
            if (uuid == null) {
                return CompletableFuture.completedFuture("jogador-nao-encontrado");
            }
            return um.modifyUser(uuid, user -> {
                for (InheritanceNode n : new ArrayList<>(user.getNodes(NodeType.INHERITANCE))) {
                    if (n.getGroupName().equalsIgnoreCase(g.id())) {
                        user.data().remove(n);
                    }
                }
            }).thenApply(v -> (String) null);
        });
    }

    /** Ao ganhar um VIP permanente, os VIPs de prioridade menor saem. Os de prioridade maior ficam. */
    void limparVipsInferiores(UUID id, GroupDef g) {
        lp.getUserManager().modifyUser(id, user -> {
            for (InheritanceNode n : new ArrayList<>(user.getNodes(NodeType.INHERITANCE))) {
                GroupDef o = plugin.grupo(n.getGroupName());
                if (o != null && o.tipo() == GroupDef.Tipo.VIP && o.prioridade() < g.prioridade()) {
                    user.data().remove(n);
                }
            }
        });
    }

    private void aplicar(User user, GroupDef g, Duration dur) {
        if (dur == null) {
            // Permanente: remove outros ranks (so entre os ranks configurados) e o mesmo grupo antigo.
            for (InheritanceNode n : new ArrayList<>(user.getNodes(NodeType.INHERITANCE))) {
                GroupDef outro = plugin.grupo(n.getGroupName());
                boolean mesmo = n.getGroupName().equalsIgnoreCase(g.id());
                boolean outroRank = g.tipo() == GroupDef.Tipo.RANK && outro != null
                        && outro.tipo() == GroupDef.Tipo.RANK;
                if (mesmo || outroRank) {
                    user.data().remove(n);
                }
            }
            user.data().add(InheritanceNode.builder(g.id()).build());
        } else {
            user.data().add(InheritanceNode.builder(g.id()).expiry(dur).build(),
                    TemporaryNodeMergeStrategy.ADD_NEW_DURATION_TO_EXISTING);
        }
    }
}

/** /vip e /rank: somente OP. */
final class Comandos implements CommandExecutor, TabCompleter {
    private final TempleVIP plugin;
    private final GroupDef.Tipo tipo;

    Comandos(TempleVIP plugin, GroupDef.Tipo tipo) {
        this.plugin = plugin;
        this.tipo = tipo;
    }

    private String chaveUso() {
        return tipo == GroupDef.Tipo.VIP ? "uso-vip" : "uso-rank";
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!s.isOp()) {
            s.sendMessage(plugin.msg("sem-permissao"));
            return true;
        }
        if (a.length == 0) {
            s.sendMessage(plugin.msg(chaveUso()));
            guia(s);
            return true;
        }
        if (a[0].equalsIgnoreCase("guia") || a[0].equalsIgnoreCase("lista") || a[0].equalsIgnoreCase("ajuda")) {
            guia(s);
            return true;
        }

        TagResolver cmd = Placeholder.unparsed("comando", label);

        if (a[0].equalsIgnoreCase("remover")) {
            if (a.length < 3) {
                s.sendMessage(plugin.msg(chaveUso()));
                return true;
            }
            GroupDef g = plugin.grupo(a[2]);
            if (g != null && tipo == GroupDef.Tipo.VIP && !plugin.getConfig().getBoolean("grupos." + g.id() + ".luckperms", true)) {
                Player alvo = Bukkit.getPlayerExact(a[1]);
                if (alvo == null) { s.sendMessage(plugin.msg("jogador-nao-encontrado", Placeholder.unparsed("jogador", a[1]))); return true; }
                plugin.removerVipPersonalizado(alvo, g);
                s.sendMessage(TempleVIP.MM.deserialize("<green>Tag removida de <white>" + alvo.getName() + "</white>.</green>"));
                return true;
            }
            if (g == null || g.tipo() != tipo) {
                s.sendMessage(plugin.msg("grupo-invalido", cmd));
                return true;
            }
            String jogador = a[1];
            plugin.lpService().remover(jogador, g).handle((erro, ex) -> {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (ex != null) {
                        plugin.getLogger().warning("Erro ao remover grupo: " + ex);
                        s.sendMessage(plugin.msg("erro"));
                    } else if (erro != null) {
                        s.sendMessage(plugin.msg(erro, Placeholder.unparsed("jogador", jogador),
                                Placeholder.component("grupo", g.nomeColorido())));
                    } else {
                        s.sendMessage(plugin.msg("removido", Placeholder.unparsed("jogador", jogador),
                                Placeholder.component("grupo", g.nomeColorido())));
                    }
                });
                return null;
            });
            return true;
        }

        if (a.length < 3) {
            s.sendMessage(plugin.msg(chaveUso()));
            return true;
        }

        String jogador = a[0];
        GroupDef g = plugin.grupo(a[1]);
        if (g == null || g.tipo() != tipo) {
            s.sendMessage(plugin.msg("grupo-invalido", cmd));
            return true;
        }

        String modo = a[2].toLowerCase(Locale.ROOT);
        boolean temp;
        if (modo.equals("temp") || modo.equals("temporario") || modo.equals("temporário")) {
            temp = true;
        } else if (modo.equals("perm") || modo.equals("permanente")) {
            temp = false;
        } else {
            s.sendMessage(plugin.msg("modo-invalido"));
            return true;
        }

        Duration dur = null;
        if (temp) {
            if (a.length < 4) {
                s.sendMessage(plugin.msg(chaveUso()));
                return true;
            }
            dur = Tempo.parse(a[3]);
            if (dur == null) {
                s.sendMessage(plugin.msg("tempo-invalido"));
                return true;
            }
        }

        final Duration duracao = dur;
        if (tipo == GroupDef.Tipo.VIP && !plugin.getConfig().getBoolean("grupos." + g.id() + ".luckperms", true)) {
            Player alvo = Bukkit.getPlayerExact(jogador);
            if (alvo == null) { s.sendMessage(plugin.msg("jogador-nao-encontrado", Placeholder.unparsed("jogador", jogador))); return true; }
            plugin.definirVipPersonalizado(alvo, g, duracao);
            s.sendMessage(TempleVIP.MM.deserialize("<green>Tag <white>" + g.nome() + "</white> aplicada em <white>" + jogador + "</white>.</green>"));
            return true;
        }
        plugin.lpService().dar(jogador, g, duracao).handle((erro, ex) -> {
            Bukkit.getScheduler().runTask(plugin, () -> {
                TagResolver r = TagResolver.resolver(
                        Placeholder.unparsed("jogador", jogador),
                        Placeholder.component("grupo", g.nomeColorido()),
                        Placeholder.unparsed("tempo", duracao == null ? "" : Tempo.formatar(duracao)));
                if (ex != null) {
                    plugin.getLogger().warning("Erro ao aplicar grupo: " + ex);
                    s.sendMessage(plugin.msg("erro"));
                } else if (erro != null) {
                    s.sendMessage(plugin.msg(erro, r));
                } else {
                    s.sendMessage(plugin.msg(duracao == null ? "dado-perm" : "dado-temp", r));
                }
            });
            return null;
        });
        return true;
    }

    private void guia(CommandSender s) {
        boolean vip = tipo == GroupDef.Tipo.VIP;
        s.sendMessage(TempleVIP.MM.deserialize(vip
                ? "<gold><bold>VIPs disponíveis</bold></gold> <gray>(/vip <jogador> <nome> <temp|perm> [tempo])</gray>"
                : "<gold><bold>Ranks disponíveis</bold></gold> <gray>(/rank <jogador> <nome> <temp|perm> [tempo])</gray>"));
        for (GroupDef g : plugin.grupos().values()) {
            if (g.tipo() != tipo) {
                continue;
            }
            s.sendMessage(Component.text(" ").append(g.nomeColorido())
                    .append(Component.text(" - grupo LuckPerms: ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(plugin.getConfig().getBoolean("grupos." + g.id() + ".luckperms", true) ? g.id() : "tag via /vip (sem LuckPerms)", NamedTextColor.GRAY)));
        }
        s.sendMessage(TempleVIP.MM.deserialize("<gray>Tempo: 30s, 10m, 12h, 30d, 2w, 1mo, 1d12h</gray>"));
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> out = new ArrayList<>();
        if (!s.isOp()) {
            return out;
        }
        String ultimo = a.length == 0 ? "" : a[a.length - 1].toLowerCase(Locale.ROOT);
        boolean rem = a.length > 0 && a[0].equalsIgnoreCase("remover");
        if (a.length == 1) {
            out.add("guia");
            out.add("remover");
            for (Player p : Bukkit.getOnlinePlayers()) {
                out.add(p.getName());
            }
        } else if (rem) {
            if (a.length == 2) {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    out.add(p.getName());
                }
            } else if (a.length == 3) {
                addGrupos(out);
            }
        } else if (a.length == 2) {
            addGrupos(out);
        } else if (a.length == 3) {
            out.add("temp");
            out.add("perm");
        } else if (a.length == 4 && a[2].toLowerCase(Locale.ROOT).startsWith("t")) {
            out.addAll(List.of("30m", "12h", "7d", "30d", "2w", "1mo"));
        }
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(ultimo));
        return out;
    }

    private void addGrupos(List<String> out) {
        for (GroupDef g : plugin.grupos().values()) {
            if (g.tipo() == tipo) {
                out.add(g.id());
            }
        }
    }
}

/** /templevip reload */
final class TempleCmd implements CommandExecutor, TabCompleter {
    private final TempleVIP plugin;

    TempleCmd(TempleVIP plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!s.isOp()) {
            s.sendMessage(plugin.msg("sem-permissao"));
            return true;
        }
        if (a.length >= 1 && a[0].equalsIgnoreCase("reload")) {
            plugin.recarregar();
            s.sendMessage(plugin.msg("recarregado"));
        } else {
            s.sendMessage(TempleVIP.MM.deserialize("<yellow>Uso: <white>/templevip reload</white></yellow>"));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        if (s.isOp() && a.length == 1) {
            return List.of("reload");
        }
        return List.of();
    }
}

/** Eventos do Bukkit. */
final class Eventos implements Listener {
    private final TempleVIP plugin;

    Eventos(TempleVIP plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void entrar(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        enviarPacote(p);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) {
                plugin.tags().atualizar(p);
            }
        }, 20L);
    }

    /** Envia o resource pack das tags se pacote.url estiver preenchido no config.yml. */
    private void enviarPacote(Player p) {
        FileConfiguration c = plugin.getConfig();
        String url = c.getString("pacote.url", "");
        if (url == null || url.isBlank()) {
            return;
        }
        byte[] hash = null;
        String sha = c.getString("pacote.sha1", "");
        if (sha != null && sha.length() == 40) {
            try {
                hash = new byte[20];
                for (int i = 0; i < 20; i++) {
                    hash[i] = (byte) Integer.parseInt(sha.substring(i * 2, i * 2 + 2), 16);
                }
            } catch (NumberFormatException ex) {
                hash = null;
            }
        }
        Component aviso = TempleVIP.MM.deserialize(c.getString("pacote.mensagem", "<yellow>Aceite o pacote de texturas para ver as tags.</yellow>"));
        UUID id = UUID.nameUUIDFromBytes("templevip-tags".getBytes());
        p.setResourcePack(id, url, hash, aviso, c.getBoolean("pacote.obrigatorio", false));
    }

    @EventHandler
    public void mudouMundo(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) {
                plugin.tags().atualizar(p);
            }
        }, 2L);
    }

    @EventHandler
    public void sair(PlayerQuitEvent e) {
        plugin.tags().limparJogador(e.getPlayer());
    }

    /** Fogos da celebracao nunca causam dano. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void danoFogos(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Firework f
                && f.getPersistentDataContainer().has(plugin.fogoKey(), PersistentDataType.BYTE)) {
            e.setCancelled(true);
        }
    }
}

/** Titulo, fogos, musica e anuncio global. */
final class Celebration {
    private static final FireworkEffect.Type[] TIPOS = {
            FireworkEffect.Type.BALL_LARGE, FireworkEffect.Type.STAR,
            FireworkEffect.Type.BURST, FireworkEffect.Type.BALL
    };

    private final TempleVIP plugin;
    private final Map<String, Long> recentes = new HashMap<>();

    Celebration(TempleVIP plugin) {
        this.plugin = plugin;
    }

    void celebrar(Player p, GroupDef g) {
        FileConfiguration c = plugin.getConfig();
        if (!c.getBoolean("celebracao.ativado", true)) {
            return;
        }
        String chave = p.getUniqueId() + ":" + g.id();
        long agora = System.currentTimeMillis();
        Long ultimo = recentes.get(chave);
        if (ultimo != null && agora - ultimo < 3000) {
            return;
        }
        recentes.put(chave, agora);

        MiniMessage mm = TempleVIP.MM;
        TagResolver r = TagResolver.resolver(
                Placeholder.unparsed("jogador", p.getName()),
                Placeholder.component("vip", g.nomeColorido()), Placeholder.component("tagdovip", g.nomeColorido()));
        Title.Times tempos = Title.Times.times(Duration.ofMillis(500), Duration.ofSeconds(5), Duration.ofSeconds(1));

        // Quem recebeu
        p.showTitle(Title.title(
                mm.deserialize(c.getString("celebracao.titulo", ""), r),
                mm.deserialize(c.getString("celebracao.subtitulo", ""), r),
                tempos));
        for (String linha : c.getStringList("celebracao.chat")) {
            p.sendMessage(mm.deserialize(linha, r));
        }
        tocar(p, c.getStringList("celebracao.musica"));
        fogos(p, g);

        // Todos os jogadores
        if (c.getBoolean("global.ativado", true)) {
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (!o.getUniqueId().equals(p.getUniqueId())) {
                    o.showTitle(Title.title(
                            mm.deserialize(c.getString("global.titulo", ""), r),
                            mm.deserialize(c.getString("global.subtitulo", ""), r),
                            tempos));
                }
                for (String linha : c.getStringList("global.chat")) {
                    o.sendMessage(mm.deserialize(linha, r));
                }
                tocar(o, c.getStringList("global.som"));
            }
        }
    }

    private void tocar(Player p, List<String> lista) {
        for (String linha : lista) {
            String[] x = linha.split(";");
            if (x.length < 1 || x[0].isBlank()) {
                continue;
            }
            String som = x[0].trim();
            float volume = U.num(x, 1, 1.0f);
            float pitch = U.num(x, 2, 1.0f);
            long atraso = (long) U.num(x, 3, 0f);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) {
                    p.playSound(p.getLocation(), som, SoundCategory.MASTER, volume, pitch);
                }
            }, Math.max(1L, atraso));
        }
    }

    private void fogos(Player p, GroupDef g) {
        FileConfiguration c = plugin.getConfig();
        final int quantidade = c.getInt("celebracao.fogos.quantidade", 12);
        final long intervalo = Math.max(1L, c.getLong("celebracao.fogos.intervalo-ticks", 8L));
        final double raio = c.getDouble("celebracao.fogos.raio", 3.0);
        final int poder = c.getInt("celebracao.fogos.poder", 1);

        List<String> hex = g.fogos().isEmpty() ? List.of(g.cor()) : g.fogos();
        List<Color> cores = new ArrayList<>();
        for (String h : hex) {
            cores.add(U.bk(h));
        }

        new BukkitRunnable() {
            int feitos = 0;

            @Override
            public void run() {
                if (!p.isOnline() || feitos >= quantidade) {
                    cancel();
                    return;
                }
                feitos++;
                ThreadLocalRandom rnd = ThreadLocalRandom.current();
                double ang = rnd.nextDouble() * Math.PI * 2;
                double dist = rnd.nextDouble() * raio;
                Location l = p.getLocation().clone().add(Math.cos(ang) * dist, Math.max(0.8, p.getEyeHeight() - 0.25), Math.sin(ang) * dist);
                FireworkEffect efeito = FireworkEffect.builder()
                        .with(TIPOS[rnd.nextInt(TIPOS.length)])
                        .withColor(cores)
                        .withFade(cores.get(rnd.nextInt(cores.size())))
                        .flicker(true)
                        .trail(true)
                        .build();
                l.getWorld().spawn(l, Firework.class, f -> {
                    FireworkMeta meta = f.getFireworkMeta();
                    meta.addEffect(efeito);
                    meta.setPower(poder);
                    f.setFireworkMeta(meta);
                    f.getPersistentDataContainer().set(plugin.fogoKey(), PersistentDataType.BYTE, (byte) 1);
                });
            }
        }.runTaskTimer(plugin, 5L, intervalo);
    }
}

/** Tag em pixel art e nome com gradiente em cima da cabeca (TextDisplay que acompanha o jogador). */
final class TagManager {
    private static final String TIME_PROPRIO = "tvip_oculto";

    private final TempleVIP plugin;
    private final LuckPerms lp;
    private final Map<UUID, List<TextDisplay>> displays = new HashMap<>();
    private final Map<UUID, String> assinaturas = new HashMap<>();
    private final Map<String, Team.OptionStatus> originais = new HashMap<>();
    private final Set<UUID> noTimeProprio = new HashSet<>();
    private BukkitTask tarefa;
    private BukkitTask seguirTarefa;

    TagManager(TempleVIP plugin, LuckPerms lp) {
        this.plugin = plugin;
        this.lp = lp;
    }

    void iniciar() {
        parar();
        removerTodos();
        tarefa = Bukkit.getScheduler().runTaskTimer(plugin, this::manter, 40L, 20L);
        seguirTarefa = Bukkit.getScheduler().runTaskTimer(plugin, this::seguir, 1L, 1L);
        for (Player p : Bukkit.getOnlinePlayers()) {
            atualizar(p);
        }
    }

    void parar() {
        if (tarefa != null) {
            tarefa.cancel();
            tarefa = null;
        }
        if (seguirTarefa != null) {
            seguirTarefa.cancel();
            seguirTarefa = null;
        }
    }

    void removerTodos() {
        for (List<TextDisplay> l : displays.values()) {
            for (TextDisplay d : l) {
                d.remove();
            }
        }
        displays.clear();
        assinaturas.clear();
        restaurarNomes();
    }

    void remover(Player p) {
        List<TextDisplay> l = displays.remove(p.getUniqueId());
        assinaturas.remove(p.getUniqueId());
        if (l != null) {
            for (TextDisplay d : l) {
                d.remove();
            }
        }
    }

    /** Chamado quando o jogador sai do servidor. */
    void limparJogador(Player p) {
        remover(p);
        if (noTimeProprio.remove(p.getUniqueId())) {
            Team t = Bukkit.getScoreboardManager().getMainScoreboard().getTeam(TIME_PROPRIO);
            if (t != null) {
                t.removeEntry(p.getName());
            }
        }
    }

    /** Reconstroi a tag e o nome do jogador. */
    void atualizar(Player p) {
        remover(p);
        FileConfiguration c = plugin.getConfig();
        boolean tagsOn = c.getBoolean("tags.ativado", true);
        boolean nomeOn = c.getBoolean("nome.ativado", true);
        if ((!tagsOn && !nomeOn) || p.isDead()) {
            return;
        }
        List<GroupDef> alvo = escolher(p);
        List<TextDisplay> lista = new ArrayList<>();
        if (tagsOn) {
            double base = c.getDouble("tags.altura-base", 0.95);
            double esp = c.getDouble("tags.espacamento", 0.30);
            for (int i = 0; i < alvo.size(); i++) {
                int linhaDeBaixo = alvo.size() - 1 - i;
                lista.add(criarTag(p, alvo.get(i), (float) (base + linhaDeBaixo * esp)));
            }
        }
        if (nomeOn) {
            lista.add(criarNome(p, alvo.isEmpty() ? null : alvo.get(0)));
            ocultarNomeOriginal(p);
        }
        displays.put(p.getUniqueId(), lista);
        assinaturas.put(p.getUniqueId(), assinatura(alvo));
    }

    /**
     * Roda todo tick: os displays NAO sao montados no jogador (isso bloqueava teleportes e portais),
     * eles apenas acompanham a posicao dele.
     */
    private void seguir() {
        List<Player> refazer = null;
        for (Map.Entry<UUID, List<TextDisplay>> e : displays.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || !p.isOnline()) {
                continue;
            }
            Location alvo = p.getLocation().add(0, p.getHeight(), 0);
            for (TextDisplay d : e.getValue()) {
                if (!d.isValid()) {
                    continue;
                }
                if (!d.getWorld().equals(p.getWorld())) {
                    if (refazer == null) {
                        refazer = new ArrayList<>();
                    }
                    if (!refazer.contains(p)) {
                        refazer.add(p);
                    }
                    continue;
                }
                d.teleport(alvo);
            }
        }
        if (refazer != null) {
            for (Player p : refazer) {
                atualizar(p);
            }
        }
    }

    /** Roda a cada 1s: recria o que se perdeu e atualiza grupos que expiraram. */
    private void manter() {
        FileConfiguration c = plugin.getConfig();
        boolean ativo = c.getBoolean("tags.ativado", true) || c.getBoolean("nome.ativado", true);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!ativo) {
                remover(p);
                continue;
            }
            revisar(p);
        }
    }

    /** So reconstroi se os grupos mudaram ou se algo se perdeu. */
    void revisar(Player p) {
        if (p.isDead()) {
            return;
        }
        List<TextDisplay> atuais = displays.get(p.getUniqueId());
        String sig = assinatura(escolher(p));
        if (atuais == null || !sig.equals(assinaturas.get(p.getUniqueId())) || !integro(p, atuais)) {
            atualizar(p);
            return;
        }
        if (plugin.getConfig().getBoolean("nome.ativado", true)) {
            ocultarNomeOriginal(p);
        }
    }

    private boolean integro(Player p, List<TextDisplay> lista) {
        for (TextDisplay d : lista) {
            if (!d.isValid() || !d.getWorld().equals(p.getWorld())) {
                return false;
            }
        }
        return true;
    }

    private String assinatura(List<GroupDef> l) {
        StringBuilder sb = new StringBuilder();
        for (GroupDef g : l) {
            sb.append(g.id()).append(';');
        }
        return sb.toString();
    }

    /** Retorna {rank, vip} de maior prioridade (null se nao tiver). */
    GroupDef[] rankEVip(Player p) {
        User u = lp.getUserManager().getUser(p.getUniqueId());
        GroupDef rank = null;
        GroupDef vip = null;
        if (u == null) {
            return new GroupDef[] {null, null};
        }
        for (Group g : u.getInheritedGroups(u.getQueryOptions())) {
            GroupDef d = plugin.grupo(g.getName());
            if (d == null || !plugin.getConfig().getBoolean("grupos." + d.id() + ".luckperms", true)) {
                continue;
            }
            if (d.tipo() == GroupDef.Tipo.RANK) {
                if (rank == null || d.prioridade() > rank.prioridade()) {
                    rank = d;
                }
            } else if (vip == null || d.prioridade() > vip.prioridade()) {
                vip = d;
            }
        }
        GroupDef custom = plugin.vipPersonalizado(p);
        if (custom != null && (vip == null || custom.prioridade() > vip.prioridade())) vip = custom;
        return new GroupDef[] {rank, vip};
    }

    /** Grupos que aparecem: por padrao UM so (rank tem preferencia; sem rank, o vip mais alto). */
    private List<GroupDef> escolher(Player p) {
        GroupDef[] rv = rankEVip(p);
        List<GroupDef> r = new ArrayList<>();
        String modo = plugin.getConfig().getString("tags.mostrar", "um");
        if ("um".equalsIgnoreCase(modo)) {
            if (rv[1] != null && rv[1].id().equalsIgnoreCase("vip_gl")) {
                r.add(rv[1]);
            } else if (rv[0] != null) {
                r.add(rv[0]);
            } else if (rv[1] != null) {
                r.add(rv[1]);
            }
            return r;
        }
        List<String> ordem = plugin.getConfig().getStringList("tags.ordem");
        if (ordem.isEmpty()) {
            ordem = List.of("rank", "vip");
        }
        for (String o : ordem) {
            if (o.equalsIgnoreCase("rank") && rv[0] != null) {
                r.add(rv[0]);
            } else if (o.equalsIgnoreCase("vip") && rv[1] != null) {
                r.add(rv[1]);
            }
        }
        return r;
    }

    private TextDisplay criarTag(Player p, GroupDef g, float y) {
        FileConfiguration c = plugin.getConfig();
        float escala = (float) c.getDouble("tags.escala", 2.0);
        int alfa = Math.max(0, Math.min(255, c.getInt("tags.opacidade-fundo", 255)));
        boolean modoGlifo = "glifo".equalsIgnoreCase(c.getString("tags.modo", "glifo"))
                && g.glifo() != null && !g.glifo().isBlank();
        Component texto;
        Color fundoArgb;
        boolean sombra;
        if (modoGlifo) {
            // Imagem da tag (resource pack): sem fundo e sem sombra, a propria imagem ja tem borda e sombra.
            texto = Component.text(g.glifo()).color(NamedTextColor.WHITE);
            fundoArgb = Color.fromARGB(0, 0, 0, 0);
            sombra = false;
        } else {
            texto = Component.text(" " + g.tagTexto() + " ")
                    .color(U.tc(g.corTexto()))
                    .decoration(TextDecoration.BOLD, g.negrito());
            Color fundo = U.bk(g.corFundo());
            fundoArgb = Color.fromARGB(alfa, fundo.getRed(), fundo.getGreen(), fundo.getBlue());
            sombra = g.sombra();
        }
        return novoDisplay(p, texto, fundoArgb, sombra, y, escala);
    }

    private TextDisplay criarNome(Player p, GroupDef g) {
        FileConfiguration c = plugin.getConfig();
        float y = (float) c.getDouble("nome.altura", 0.50);
        float escala = (float) c.getDouble("nome.escala", 1.0);
        int alfa = Math.max(0, Math.min(255, c.getInt("nome.fundo-alpha", 64)));
        return novoDisplay(p, nomeComGradiente(p, g), Color.fromARGB(alfa, 0, 0, 0), true, y, escala);
    }

    /** Nome do jogador em gradiente com a cor do grupo exibido. */
    private Component nomeComGradiente(Player p, GroupDef g) {
        FileConfiguration c = plugin.getConfig();
        String mm;
        if (g == null) {
            mm = "<color:" + c.getString("nome.cor-padrao", "#FFFFFF") + "><n></color>";
        } else if (!c.getBoolean("nome.gradiente", true)) {
            mm = "<color:" + g.corFundo() + "><n></color>";
        } else if (g.gradiente() != null && g.gradiente().size() >= 2) {
            mm = "<gradient:" + String.join(":", g.gradiente()) + "><n></gradient>";
        } else {
            String claro = U.misturar(g.corFundo(), "#FFFFFF", 0.40);
            String escuro = U.misturar(g.corFundo(), "#000000", 0.45);
            mm = "<gradient:" + claro + ":" + g.corFundo() + ":" + escuro + "><n></gradient>";
        }
        return TempleVIP.MM.deserialize(mm, Placeholder.unparsed("n", p.getName()));
    }

    private TextDisplay novoDisplay(Player p, Component texto, Color fundo, boolean sombra, float y, float escala) {
        FileConfiguration c = plugin.getConfig();
        float visao = (float) c.getDouble("tags.distancia-visao", 0.6);
        TextDisplay d = p.getWorld().spawn(p.getLocation().add(0, p.getHeight(), 0), TextDisplay.class, t -> {
            t.setPersistent(false);
            t.text(texto);
            t.setBillboard(Display.Billboard.CENTER);
            t.setDefaultBackground(false);
            t.setBackgroundColor(fundo);
            t.setShadowed(sombra);
            t.setSeeThrough(false);
            t.setAlignment(TextDisplay.TextAlignment.CENTER);
            t.setLineWidth(1000);
            t.setViewRange(visao);
            t.setTeleportDuration(2);
            t.setTransformation(new Transformation(
                    new Vector3f(0f, y, 0f),
                    new AxisAngle4f(),
                    new Vector3f(escala, escala, escala),
                    new AxisAngle4f()));
        });
        if (c.getBoolean("tags.ocultar-de-si-mesmo", true)) {
            p.hideEntity(plugin, d);
        }
        return d;
    }

    /** Esconde o nome original (o nome novo e o display com gradiente). */
    private void ocultarNomeOriginal(Player p) {
        if (!plugin.getConfig().getBoolean("nome.ocultar-original", true)) {
            return;
        }
        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        Team t = sb.getEntryTeam(p.getName());
        if (t == null) {
            t = sb.getTeam(TIME_PROPRIO);
            if (t == null) {
                t = sb.registerNewTeam(TIME_PROPRIO);
            }
            t.addEntry(p.getName());
            noTimeProprio.add(p.getUniqueId());
        }
        Team.OptionStatus atual = t.getOption(Team.Option.NAME_TAG_VISIBILITY);
        if (atual != Team.OptionStatus.NEVER) {
            originais.putIfAbsent(t.getName(), atual);
            t.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER);
        }
    }

    /** Devolve a visibilidade original dos nomes (ao desligar ou recarregar). */
    private void restaurarNomes() {
        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        for (Map.Entry<String, Team.OptionStatus> e : originais.entrySet()) {
            Team t = sb.getTeam(e.getKey());
            if (t != null && !TIME_PROPRIO.equals(e.getKey())) {
                t.setOption(Team.Option.NAME_TAG_VISIBILITY, e.getValue());
            }
        }
        originais.clear();
        Team proprio = sb.getTeam(TIME_PROPRIO);
        if (proprio != null) {
            proprio.unregister();
        }
        noTimeProprio.clear();
    }
}

/** Placeholders do PlaceholderAPI: %templevip_rank% %templevip_vip% %templevip_chat% %templevip_both% */
final class Expansao extends PlaceholderExpansion {
    private final TempleVIP plugin;

    Expansao(TempleVIP plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "templevip";
    }

    @Override
    public String getAuthor() {
        return "TempleVIP";
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer off, String params) {
        if (off == null) {
            return "";
        }
        Player p = off.getPlayer();
        if (p == null) {
            return "";
        }
        GroupDef[] rv = plugin.tags().rankEVip(p);
        String esp = plugin.getConfig().getString("placeholders.espaco-depois", " ");
        switch (params.toLowerCase(Locale.ROOT)) {
            case "rank":
                return texto(rv[0], esp);
            case "vip":
                return texto(rv[1], esp);
            case "chat":
            case "tag":
                // Rank tem preferencia; sem rank (ou so default), mostra o VIP.
                return texto(rv[0] != null ? rv[0] : rv[1], esp);
            case "both":
            case "ambos":
                return texto(rv[0], esp) + texto(rv[1], esp);
            default:
                return null;
        }
    }

    private String texto(GroupDef g, String esp) {
        if (g == null) {
            return "";
        }
        String s = g.glifo() != null && !g.glifo().isBlank() ? g.glifo() : "[" + g.nome() + "]";
        return s + esp;
    }
}
