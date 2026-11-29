package dev.societybots.fabric;

import dev.societybots.core.*;
import java.io.*;
import java.math.*;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;

final class StaffEconomy {
    private StaffEconomy() {}
    record SignedWorker(StaffTables.Entry member,UUID contract) {
        BotOccupation role() { return member.role(); }
    }
    record Snapshot(StaffTables.Tables tables,Properties settings,boolean ready,Map<UUID,SignedWorker> signed) {
        SignedWorker civilian(UUID worker) {
            var row=signed.get(worker);
            return row==null || row.role().profession().military()?null:row;
        }
        SignedWorker civilianWork(UUID worker) {
            return civilian(worker);
        }
    }
    static Snapshot read(ServerPlayerEntity owner) {
        var home=owner.getServer().getSavePath(WorldSavePath.ROOT);
        var id=owner.getUuid();
        var properties=new Properties();
        String currency="note";
        try {
            properties=readSettings(home);
            currency=properties.getProperty(id+".display.currency","note");
            if(!currency.matches("[a-z][a-z0-9_]{0,39}|personal:[0-9a-f-]{36}")) throw new IOException("invalid staff currency");
            var payroll=PayrollJournal.read(home.resolve("societybots-payroll.tsv"));
            var registered=new HashMap<UUID,Roster.Bot>();
            BotLifecycle.entries(owner.getServer()).forEach(bot->registered.put(bot.id(),bot));
            LeadershipJournal trained=null;
            try { trained=LiveLeadership.read(owner.getServer()); } catch(IOException ignored) {}
            var people=new ArrayList<StaffTables.Entry>();
            var signed=new HashMap<UUID,SignedWorker>();
            for(var state:payroll.entries()) {
                var e=state.agreement();
                var bot=registered.get(e.bot());
                if(bot==null || !id.equals(e.employer()) || e.terms()==null || e.scheme()==Employment.Scheme.INDEPENDENT) continue;
                var skill=bot.skills();
                var profession=state.signedJob();
                if(profession==null) profession=bot.defaultContractProfession(e.scheme());
                boolean bought=e.scheme()==Employment.Scheme.BUYOUT;
                if(bought && profession==BotOccupation.Profession.HOUSEHOLD_STEWARD) profession=BotOccupation.Profession.NONE;
                var labor=bought?BotOccupation.Labor.OWNED_LABOR:BotOccupation.Labor.STANDARD;
                var role=new BotOccupation(e.scheme(),id,labor,profession,BotOccupation.Branch.AUTO);
                var entry=new StaffTables.Entry(bot.id(),bot.name(),role,skill,
                        bot.profession()==BotOccupation.Profession.OFFICER || trained!=null
                                && trained.practice(bot.id(),StaffTables.Seat.OFFICER).specialist(false),state.price(),e.nextPeriod());
                people.add(entry);
                signed.put(bot.id(),new SignedWorker(entry,e.contractId()));
            }
            return new Snapshot(StaffTables.project(id,people,seat(properties,id,"steward"),seat(properties,id,"officer"),
                    Math.max(0,owner.getServer().getOverworld().getTime()),currency,quote(currency)),properties,true,Map.copyOf(signed));
        } catch(IOException | IllegalArgumentException invalid) {
            return new Snapshot(StaffTables.project(id,List.of(),null,null,0,"note",Optional.empty()),properties,false,Map.of());
        }
    }
    static Properties readSettings(Path home) throws IOException {
        var properties=new Properties();
        var file=home.resolve("societybots-staff-settings.properties");
        if(Files.exists(file)) {
            if(Files.size(file)>262_144) throw new IOException("staff settings size");
            try(var reader=Files.newBufferedReader(file)) { properties.load(reader); }
        }
        return properties;
    }
    private static UUID seat(Properties p,UUID owner,String key) {
        var value=p.getProperty(owner+".seat."+key);
        return value==null?null:UUID.fromString(value);
    }
    static int paySchedule(Properties p,UUID owner) {
        try {
            int value=Integer.parseInt(p.getProperty(owner+".pay.offset","0"));
            return PayrollWindow.valid(value)?value:PayrollWindow.OFF;
        } catch(NumberFormatException invalid) { return PayrollWindow.OFF; }
    }
    static boolean paySchedule(ServerPlayerEntity owner,int value) {
        var snapshot=read(owner);
        if(!snapshot.ready() || !PayrollWindow.valid(value)) return false;
        snapshot.settings().setProperty(owner.getUuid()+".pay.offset",Integer.toString(value));
        return write(owner,snapshot.settings());
    }
    static boolean currency(ServerPlayerEntity owner,String currency) {
        if(quote(currency).isEmpty()) return false;
        var snapshot=read(owner);
        if(!snapshot.ready()) return false;
        snapshot.settings().setProperty(owner.getUuid()+".display.currency",currency);
        return write(owner,snapshot.settings());
    }
    static boolean propose(ServerPlayerEntity owner,UUID target,BigDecimal wage,String shownCurrency) {
        return propose(owner,target,wage,shownCurrency,true);
    }
    static boolean proposeFee(ServerPlayerEntity owner,UUID target,BigDecimal wage,String currency) {
        return propose(owner,target,wage,currency,false);
    }
    private static boolean propose(ServerPlayerEntity owner,UUID target,BigDecimal wage,String currency,boolean displayOnly) {
        var snap=read(owner);
        if(!snap.ready() || (displayOnly && !snap.tables().displayCurrency().equals(currency))
                || (!displayOnly && bankCurrencies(snap.tables().displayCurrency()).stream().noneMatch(c->c.id().equals(currency)))) return false;
        var entry=java.util.stream.Stream.concat(snap.tables().household().stream(),snap.tables().military().stream())
                .map(StaffTables.Row::member).filter(Objects::nonNull).filter(e->e.id().equals(target)).findFirst();
        var rate=quote(currency);
        if(entry.isEmpty() || rate.isEmpty()) return false;
        try {
            var offer=WagePricing.custom(target,rate.get().currency(),wage,WagePricing.SERVER_MONTH_TICKS,rate.get().scale());
            snap.settings().setProperty(owner.getUuid()+".proposal."+target,offer.currency()+" "+offer.wage().toPlainString());
            return write(owner,snap.settings());
        } catch(IllegalArgumentException invalid) { return false; }
    }
    record Nomination(UUID candidate,UUID contract,boolean officer,String previous) {}
    static Optional<Nomination> nomination(ServerPlayerEntity owner,UUID target,boolean officer) {
        var state=read(owner);
        if(!state.ready()) return Optional.empty();
        var seats=java.util.stream.Stream.concat(state.tables().household().stream(),state.tables().military().stream());
        var chosen=seats.map(StaffTables.Row::member).filter(Objects::nonNull).filter(e->e.id().equals(target)).findFirst().orElse(null);
        if(!StaffTables.mayAppoint(owner.getUuid(),chosen,officer?StaffTables.Seat.OFFICER:StaffTables.Seat.STEWARD))
            return Optional.empty();
        String prefix=owner.getUuid()+".seat.";
        if(target.toString().equals(state.settings().getProperty(prefix+(officer?"steward":"officer")))) return Optional.empty();
        String previous=state.settings().getProperty(prefix+(officer?"officer":"steward"),"");
        try {
            var path=owner.getServer().getSavePath(WorldSavePath.ROOT).resolve("societybots-payroll.tsv");
            return PayrollJournal.read(path).entries().stream().map(Payroll.State::agreement)
                    .filter(e->target.equals(e.bot()) && owner.getUuid().equals(e.employer()) && e.scheme()==Employment.Scheme.WAGED)
                    .findFirst().map(e->new Nomination(target,e.contractId(),officer,previous));
        } catch(IOException invalid) { return Optional.empty(); }
    }
    static boolean appoint(ServerPlayerEntity owner,UUID target,boolean officer,boolean remove) {
        var snap=read(owner);
        if(!snap.ready()) return false;
        String key=owner.getUuid()+".seat."+(officer?"officer":"steward");
        String other=owner.getUuid()+".seat."+(officer?"steward":"officer");
        var setting=snap.settings();
        var source=officer?snap.tables().military():snap.tables().household();
        if(remove) {
            if(source.get(0).member()==null || !target.equals(source.get(0).member().id())) return false;
            setting.remove(key);
        } else {
            var roster=java.util.stream.Stream.concat(snap.tables().household().stream(),snap.tables().military().stream());
            var chosen=roster.map(StaffTables.Row::member).filter(Objects::nonNull)
                    .filter(e->e.id().equals(target)).findFirst().orElse(null);
            if(target.toString().equals(setting.getProperty(other)) || !StaffTables.mayAppoint(owner.getUuid(),chosen,
                    officer?StaffTables.Seat.OFFICER:StaffTables.Seat.STEWARD)) return false;
            setting.setProperty(key,target.toString());
        }
        return write(owner,setting);
    }
    /** Match exact worker UUIDs only; never remove another clerk's or officer's appointment. */
    static boolean clearDismissedSeats(ServerPlayerEntity owner,UUID worker) {
        try {
            var home=owner.getServer().getSavePath(WorldSavePath.ROOT);
            var props=readSettings(home);
            String prefix=owner.getUuid()+".seat.";
            boolean changed=props.remove(prefix+"steward",worker.toString());
            changed=props.remove(prefix+"officer",worker.toString()) || changed;
            return !changed || write(owner,props);
        } catch(IOException | IllegalArgumentException unavailable) { return false; }
    }
    private static boolean write(ServerPlayerEntity owner,Properties properties) {
        Path temp=null;
        try {
            var home=owner.getServer().getSavePath(WorldSavePath.ROOT);
            temp=Files.createTempFile(home,"societybots-staff-",".tmp");
            try(var writer=Files.newBufferedWriter(temp)) { properties.store(writer,"Staff display and draft terms; not signed contracts"); }
            Files.move(temp,home.resolve("societybots-staff-settings.properties"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch(IOException error) { return false; }
        finally { if(temp!=null) try { Files.deleteIfExists(temp); } catch(IOException ignored) { } }
    }
    static List<StaffCurrencies.Choice> bankCurrencies(String current) {
        if(!FabricLoader.getInstance().isModLoaded("bankmod")) return List.of();
        try {
            var api=Class.forName("dev.jdguo.bank.api.TollSettlement");
            if(!(api.getMethod("currencies").invoke(null) instanceof String raw) || raw.length()>1_000_000)
                return List.of();
            var list=com.google.gson.JsonParser.parseString(raw).getAsJsonArray();
            var rows=new ArrayList<StaffCurrencies.Choice>();
            for(var item:list) {
                if(!item.isJsonObject()) continue;
                var entry=item.getAsJsonObject();
                if(!entry.has("id") || !entry.has("name") || !entry.get("id").isJsonPrimitive()
                        || !entry.get("name").isJsonPrimitive()) continue;
                try { rows.add(new StaffCurrencies.Choice(entry.get("id").getAsString(),entry.get("name").getAsString())); }
                catch(IllegalArgumentException invalid) { /* ignore unsupported or malformed entries */ }
            }
            return StaffCurrencies.select(rows,current,id->quote(id).isPresent());
        } catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return List.of(); }
    }
    static Optional<WagePricing.Quote> quote(String id) {
        if("diamond".equals(id)) return Optional.of(new WagePricing.Quote(id,BigDecimal.ONE,0));
        if(id==null || !FabricLoader.getInstance().isModLoaded("bankmod")) return Optional.empty();
        try {
            var books=Class.forName("dev.jdguo.bank.persistence.BankRuntime").getMethod("books").invoke(null);
            if(books==null) return Optional.empty();
            var type=books.getClass();
            BigDecimal units;
            int scale;
            if(id.startsWith("personal:")) {
                var series=type.getMethod("personalNoteById",UUID.class).invoke(books,UUID.fromString(id.substring(9)));
                if(series==null || Boolean.TRUE.equals(series.getClass().getMethod("bankrupt").invoke(series))) return Optional.empty();
                var price=(BigDecimal)type.getMethod("personalDiamondPrice",series.getClass()).invoke(books,series);
                if(price==null || price.signum()<=0) return Optional.empty();
                units=BigDecimal.ONE.divide(price,12,RoundingMode.HALF_EVEN);
                scale=4;
            } else {
                units=(BigDecimal)type.getMethod("unitsPer",String.class,String.class).invoke(books,id,"diamond");
                scale=id.equals("note")?4:0;
            }
            if(units==null || units.signum()<=0) return Optional.empty();
            return Optional.of(new WagePricing.Quote(id,units.setScale(12,RoundingMode.HALF_EVEN),scale));
        } catch(ReflectiveOperationException | RuntimeException | LinkageError ignored) { return Optional.empty(); }
    }
}
