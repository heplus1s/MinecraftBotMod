package dev.societybots.militia;

public final class WorkerWork {
   public static final int MAX_FOOD = 20;
   public static final int MEAL_BELOW = 12;
   public static final int STOP_BELOW = 5;
   public static final int ACTIONS_PER_FOOD = 8;

   private WorkerWork() {
   }

   public static boolean needsRecovery(float var0, float var1, boolean var2) {
      return var0 < var1 * (var2 ? 0.7F : 0.3F);
   }

   public static enum Kind {
      IDLE,
      FARM,
      HAUL;
   }

   public static enum State {
      IDLE("东家，等您派活。"),
      WORKING("东家，我正忙着。"),
      NO_FOOD("东家，粮箱空了。给口吃的，我接着干。"),
      HURT("我受了伤，先回营地歇会儿。"),
      NO_ACCESS("这块地如今不归咱们使，我先停手。"),
      UNAVAILABLE("工位没准备好，活儿先搁一搁。"),
      SUPPLY_FAILED("准备种子失败：材料箱缺失、无种子或路线超时，已停止派工；现有物品保留。"),
      WAGE_DUE("东家，这期工钱还没结。"),
      TRADING("价签已挂，交割前我先候着。"),
      FREE("解了差事，我去寻个落脚处。"),
      DESERTED("旧东家失了信，别逼我动手。"),
      BANDIT("站住！要谈就先放下兵器。"),
      SURRENDER("住手！我认输，听您发落。"),
      SETTLING("听说前头立了新村，我去寻个落脚处。"),
      ARCADE("东家无差，我去游艺台歇口气。"),
      BLOCKED("东西送不进去，我先守着货。");

      private final String line;

      private State(String var3) {
         this.line = var3;
      }

      public String line() {
         return this.line;
      }
   }
}
