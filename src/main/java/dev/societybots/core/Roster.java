package dev.societybots.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;

/** World-local roster. Invalid files are never silently overwritten. */
public final class Roster {
    public static final int MAX = 8;
    private static final List<String> NAMES = List.of("Milo", "Rin", "Juniper", "Aster", "Willow", "Rowan",
            "Nori", "Clover", "Iris", "Hazel", "Maple", "Sage", "Wren", "Poppy", "Briar", "Fern");
    public record Home(String dimension, int x, int y, int z) {
        public Home {
            if (dimension == null || !dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")
                    || Math.abs((long)x) >= 30000000 || Math.abs((long)z) >= 30000000
                    || Math.abs((long)y) > 2048) throw new IllegalArgumentException("invalid home");
        }
    }
    public record Bot(UUID id, String name, Home home, ResidentSkills.Origin skillOrigin, SpawnPreset preset) {
        public Bot(UUID id,String name,Home home,ResidentSkills.Origin skillOrigin) { this(id,name,home,skillOrigin,SpawnPreset.STANDARD); }
        public Bot(UUID id,String name,Home home) { this(id,name,home,ResidentSkills.Origin.STANDARD); }
        public ResidentSkills skills() { return preset.profile(ResidentSkills.initial(id,skillOrigin)); }
        /** Occupation is identity-bound. A prospective contract cannot override it. */
        public BotOccupation.Profession profession() {
            return switch(preset) {
                case SOLDIER -> BotOccupation.Profession.SOLDIER;
                case CAVALRY -> BotOccupation.Profession.CAVALRY;
                case OFFICER -> BotOccupation.Profession.OFFICER;
                default -> skillOrigin==ResidentSkills.Origin.OFFICER_SPECIALIST
                        ? BotOccupation.Profession.OFFICER : skills().specialty();
            };
        }
        public BotOccupation.Profession defaultContractProfession(Employment.Scheme scheme) {
            var p=profession();
            if(p==BotOccupation.Profession.OFFICER) return BotOccupation.Profession.SOLDIER;
            if(scheme==Employment.Scheme.BUYOUT && (p==BotOccupation.Profession.HOUSEHOLD_STEWARD
                    || p==BotOccupation.Profession.CAVALRY)) return BotOccupation.Profession.NONE;
            return p;
        }
        public Bot {
            Objects.requireNonNull(id);
            Objects.requireNonNull(home);
            Objects.requireNonNull(skillOrigin);
            Objects.requireNonNull(preset);
            if (!validName(name)) throw new IllegalArgumentException("invalid bot name");
        }
    }
    private final Path path;
    private final Map<UUID, Bot> entries = new LinkedHashMap<>();
    private Roster(Path path) { this.path = path; }
    public static boolean validName(String name) { return name != null && name.matches("[A-Za-z0-9_]{1,16}"); }
    public static Roster read(Path path) throws IOException {
        Roster out = new Roster(path);
        if (Files.notExists(path)) return out;
        if (Files.size(path)>8192) throw new IOException("roster exceeds size limit");
        var lines = Files.readAllLines(path);
        if (lines.isEmpty() || !Set.of("societybots-roster-v1","societybots-roster-v2").contains(lines.get(0)) || lines.size()>MAX+1)
            throw new IOException("invalid roster header or size");
        boolean legacy=lines.get(0).equals("societybots-roster-v1");
        try {
            for (String line : lines.subList(1, lines.size())) {
                var p = line.split("\\t", -1);
                if (p.length != (legacy?6:7)) throw new IllegalArgumentException("invalid roster row");
                var bot = new Bot(UUID.fromString(p[0]), p[1], new Home(p[2], Integer.parseInt(p[3]),
                        Integer.parseInt(p[4]), Integer.parseInt(p[5])),
                        legacy?ResidentSkills.Origin.STANDARD:ResidentSkills.Origin.valueOf(p[6]),out.readPreset(UUID.fromString(p[0])));
                if (out.has(bot.id()) || out.find(bot.name()).isPresent()) throw new IllegalArgumentException("duplicate bot");
                out.entries.put(bot.id(),bot);
            }
        } catch (IllegalArgumentException ex) { throw new IOException("invalid bot roster",ex); }
        return out;
    }
    public List<Bot> bots() { return List.copyOf(entries.values()); }
    public boolean has(UUID id) { return entries.containsKey(id); }
    public Optional<Bot> find(String name) {
        return entries.values().stream().filter(b -> b.name().equalsIgnoreCase(name)).findFirst();
    }
    public Optional<String> newName(Predicate<String> occupied) {
        return newName(occupied,()->{
            var stem=NAMES.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(NAMES.size()))
                    .toLowerCase(Locale.ROOT);
            return stem.substring(0,Math.min(6,stem.length()))+"_"+UUID.randomUUID().toString().replace("-","").substring(0,9);
        });
    }
    Optional<String> newName(Predicate<String> occupied,java.util.function.Supplier<String> candidate) {
        for(int i=0;i<12;i++) {
            String name=candidate.get();
            if(validName(name) && find(name).isEmpty() && !occupied.test(name)) return Optional.of(name);
        }
        return Optional.empty();
    }
    public void put(Bot bot) throws IOException {
        var old = entries.get(bot.id());
        if (old != null && (old.skillOrigin()!=bot.skillOrigin() || old.preset()!=bot.preset())) throw new IllegalArgumentException("cannot reroll resident origin");
        if (old != null && !old.name().equalsIgnoreCase(bot.name())) throw new IllegalArgumentException("UUID already registered");
        if (old == null && (entries.size() >= MAX || find(bot.name()).isPresent())) throw new IllegalArgumentException("roster full or name taken");
        if(old==null && (bot.preset()!=SpawnPreset.STANDARD || Files.exists(presetFile(bot.id(),false))
                || Files.exists(presetFile(bot.id(),true)))) savePreset(bot);
        entries.put(bot.id(), bot);
        try { save(); }
        catch (IOException ex) {
            if (old == null) entries.remove(bot.id()); else entries.put(old.id(),old);
            throw ex;
        }
    }
    private Path presetFile(UUID id,boolean expanded) {
        return path.toAbsolutePath().resolveSibling(expanded?"societybots-resident-presets-v2":"societybots-resident-presets")
                .resolve(id+".txt");
    }
    private SpawnPreset readPreset(UUID id) throws IOException {
        var expanded=presetFile(id,true);
        var file=Files.exists(expanded)?expanded:presetFile(id,false);
        if(Files.notExists(file)) return SpawnPreset.STANDARD;
        if(Files.size(file)>128) throw new IOException("invalid resident preset");
        return SpawnPreset.valueOf(Files.readString(file).strip());
    }
    private void savePreset(Bot bot) throws IOException {
        var expanded=presetFile(bot.id(),true);
        var file=bot.preset().ordinal()>=SpawnPreset.LEGACY_COUNT || Files.exists(expanded)?expanded:presetFile(bot.id(),false);
        Files.createDirectories(file.getParent());
        var tmp=Files.createTempFile(file.getParent(),"aptitude-",".tmp");
        try {
            Files.writeString(tmp,bot.preset().name()+"\n",StandardCharsets.UTF_8);
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }
    private void save() throws IOException {
        var content = new StringBuilder("societybots-roster-v2\n");
        for (var b : entries.values()) content.append(b.id()).append('\t').append(b.name()).append('\t')
                .append(b.home().dimension()).append('\t').append(b.home().x()).append('\t')
                .append(b.home().y()).append('\t').append(b.home().z()).append('\t').append(b.skillOrigin()).append('\n');
        var tmp = Files.createTempFile(path.toAbsolutePath().getParent(), "societybots-", ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(tmp); }
    }
}
