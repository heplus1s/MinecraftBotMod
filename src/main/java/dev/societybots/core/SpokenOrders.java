package dev.societybots.core;

import java.util.*;

/** A model-selected conversational order. Display text is never parsed as an action. */
public final class SpokenOrders {
    private SpokenOrders() {}
    public enum Kind {
        FARM(false), STOCK(false), MAINTAIN(false),
        GUARD_OWNER(true), GUARD_CLAIM(true), FOLLOW_OWNER(true), FOLLOW_OFFICER(true),
        CLEAR_HOSTILES(true), TEAM_WAR(true);
        final boolean military;
        Kind(boolean military) { this.military=military; }
    }
    public record Order(String choice,UUID speaker,UUID recipient,Kind kind,UUID objective) {
        public Order {
            if(choice==null || !choice.matches("[a-z0-9_]{1,24}") || choice.equals("wait")
                    || speaker==null || recipient==null || speaker.equals(recipient) || kind==null || objective==null)
                throw new IllegalArgumentException("invalid order");
        }
    }
    public interface Directory {
        Optional<Provisioning.Member> live(UUID member);
        /** Includes current land/site grants and, for team war, live server and participant rules. */
        boolean allows(Order order);
        long revision();
    }
    public static final class Offer {
        private final Map<String,Order> options;
        private final UUID speaker;
        private final Map<String,Group> scopes;
        private final DecisionTicket ticket;
        public Offer(UUID speaker, Collection<Order> observed, Directory directory,long now,long ttl) {
            this.speaker=Objects.requireNonNull(speaker);
            var choices=new LinkedHashMap<String,Order>();
            if(observed.size()>15) throw new IllegalArgumentException("too many orders");
            for(var order:observed)
                if(speaker.equals(order.speaker()) && currentlyAllowed(order,directory)
                        && choices.putIfAbsent(order.choice(),order)!=null)
                    throw new IllegalArgumentException("duplicate choice");
            options=Map.copyOf(choices);
            var groups=new HashMap<String,Group>();
            options.forEach((key,order)->groups.put(key,group(order,directory)));
            scopes=Map.copyOf(groups);
            var ids=new HashSet<>(options.keySet()); ids.add("wait");
            ticket=new DecisionTicket(speaker,directory.revision(),now,ttl,ids);
        }
        public UUID requestId() { return ticket.id(); }
        public Map<String,Order> options() { return options; }
        public Optional<Order> accept(String output,Directory current,long now) {
            return ticket.take(output,speaker,current.revision(),now).map(options::get)
                    .filter(order->currentlyAllowed(order,current) && scopes.get(order.choice()).equals(group(order,current)));
        }
    }
    public enum Audience { PUBLIC, GROUP, MILITARY_GROUP }
    public record Group(UUID owner,UUID unit) {
        public Group { Objects.requireNonNull(owner); Objects.requireNonNull(unit); }
    }
    private static Group group(Order order,Directory current) {
        return current.live(order.speaker()).filter(m->m.role().controller()!=null)
                .map(m->new Group(m.role().controller(),m.unit())).orElse(null);
    }
    public record Channel(Audience audience,Group group) {
        public Channel {
            Objects.requireNonNull(audience);
            if ((audience==Audience.PUBLIC)!=(group==null)) throw new IllegalArgumentException("incorrect audience scope");
        }
    }
    public enum Reply { ACCEPTED, DECLINED, DEFERRED }
    @FunctionalInterface public interface VisibleChat {
        /** Must deliver to an actual player audience allowed to see the same complete exchange. */
        boolean publish(Channel channel,UUID speaker,String line);
    }
    /** Does not execute tasks. Emits one accepted order at most, after both visible turns. */
    public static final class Exchange {
        private final Order order;
        private final Channel channel;
        private final DecisionTicket response;
        private boolean completed;
        private Exchange(Order order,Channel channel,Directory current,long now,long ttl) {
            this.order=order;
            this.channel=channel;
            response=new DecisionTicket(order.recipient(),current.revision(),now,ttl,Set.of("accept","decline","defer"));
        }
        public UUID responseId() { return response.id(); }
        public static Optional<Exchange> announce(Offer offer,String modelOutput,String recipientName,Audience audience,
                                                   Directory current,VisibleChat chat,long now,long ttl) {
            Objects.requireNonNull(audience);
            return offer.accept(modelOutput,current,now).flatMap(order->{
                if(order.kind().military!=(audience==Audience.MILITARY_GROUP)) return Optional.empty();
                var channel=new Channel(audience,audience==Audience.PUBLIC?null:group(order,current));
                var exchange=new Exchange(order,channel,current,now,ttl);
                return chat.publish(channel,order.speaker(),line(order,recipientName))
                        ?Optional.of(exchange):Optional.empty();
            });
        }
        public Optional<Order> respond(UUID actor,String modelOutput,Directory current,VisibleChat chat,long now) {
            if(completed || !order.recipient().equals(actor)) return Optional.empty();
            completed=true;
            var answer=response.take(modelOutput,actor,current.revision(),now);
            if(answer.isEmpty() || !currentlyAllowed(order,current)
                    || (channel.group()!=null && !channel.group().equals(group(order,current)))) return Optional.empty();
            var reply=switch(answer.orElseThrow()){
                case "accept" -> Reply.ACCEPTED;
                case "decline" -> Reply.DECLINED;
                default -> Reply.DEFERRED;
            };
            boolean visible=chat.publish(channel,actor,switch(reply){
                case ACCEPTED -> "收到，我接受这个任务。";
                case DECLINED -> "我不接受这个任务。";
                case DEFERRED -> "我暂时不能接这个任务。";
            });
            return visible && reply==Reply.ACCEPTED?Optional.of(order):Optional.empty();
        }
    }
    public static boolean currentlyAllowed(Order order,Directory current) {
        var speaker=current.live(order.speaker()).filter(m->m.id().equals(order.speaker())).orElse(null);
        var target=current.live(order.recipient()).filter(m->m.id().equals(order.recipient())).orElse(null);
        if(speaker==null || target==null) return false;
        var required=order.kind().military?BotOccupation.Delegation.MILITARY_DUTY:BotOccupation.Delegation.HOUSEHOLD_TASK;
        return speaker.role().mayDirect(target.role(),speaker.unit(),target.unit()).orElse(null)==required && current.allows(order);
    }
    /** Authoritative representation to show in chat when the action is actually accepted. */
    public static String line(Order order,String recipientName) {
        if(!Roster.validName(recipientName)) throw new IllegalArgumentException("invalid display name");
        return recipientName+"，"+switch(order.kind()) {
            case FARM -> "请按安排照料农田。";
            case STOCK -> "请按安排整理物资。";
            case MAINTAIN -> "请按安排进行维护。";
            case GUARD_OWNER -> "请保护队伍所属玩家。";
            case GUARD_CLAIM -> "请驻守指定领地。";
            case FOLLOW_OWNER -> "请跟随队伍所属玩家。";
            case FOLLOW_OFFICER -> "跟我行动。";
            case CLEAR_HOSTILES -> "请清理指定区域内的敌对生物。";
            case TEAM_WAR -> "请按已获准的队伍对战任务行动。";
        };
    }
}
