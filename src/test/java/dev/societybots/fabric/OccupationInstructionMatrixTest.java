package dev.societybots.fabric;

import dev.societybots.core.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static dev.societybots.InstructionRouteAssertions.*;
import static dev.societybots.core.BotOccupation.Profession.*;
import static org.junit.jupiter.api.Assertions.*;

/** t481u section two: verbatim sample bodies; addressing adds only a live Bot name. */
class OccupationInstructionMatrixTest {
    private final UUID bot=UUID.randomUUID();
    private final Map<String,UUID> names=Map.of("周禾",bot);
    private ChatWorkOrder.Draft gather(String sample,ChatWorkOrder.Kind kind) throws Exception {
        var parsed=ChatWorkOrder.parse("周禾 "+sample,names).orElseThrow(()->new AssertionError(sample));
        assertEquals(kind,parsed.kind()); assertEquals(List.of(bot),parsed.workers());
        assertTrue(ProfessionOrderText.read("@周禾 "+sample).isEmpty(),"must not be consumed as another profession");
        intakeExecutor(parsed.kind(),"WorkAssignments");
        return parsed;
    }
    private ProfessionOrderText.Request profession(String sample,String verb,BotOccupation.Profession job,String executor) throws Exception {
        var address=Mentions.address("周禾 "+sample,names.keySet());
        assertEquals(Set.of("周禾"),address.names());
        var parsed=ProfessionOrderText.read("@周禾 "+address.body()).orElseThrow(()->new AssertionError(sample));
        assertEquals("周禾",parsed.bot()); assertEquals(verb,parsed.verb());
        var actual=verb.equals("加工")?recipeProfession(parsed.variant()):ProfessionActions.actionFor(parsed.verb(),parsed.variant(),CLERK);
        assertEquals(job,actual,"explicit intent must beat an unrelated specialty");
        assertTrue(ChatWorkOrder.parse("周禾 "+sample,names).isEmpty());
        calls("fabric/SocietyBotsMod","onInitialize","fabric/ProfessionActions","handle");
        professionExecutor(job,executor); return parsed;
    }
    @Test void row01Miner() throws Exception {
        var parsed=gather("给我挖尽可能多的钻石",ChatWorkOrder.Kind.MINE_DIAMONDS);
        assertTrue(parsed.asManyAsPossible()); assertEquals(256,parsed.quota());
        assertEquals(DiamondMinePlan.Method.STAIR_STEP,DiamondMinePlan.confirmed(ChatWorkOrder.readyToStart(parsed)).method());
        calls("fabric/WorkAssignments","start","core/DiamondMinePlan","confirmed");
    }
    @Test void row01IronFromBotFeetFirstSentenceAndNamedRevision() throws Exception {
        String sample="从你脚下开始挖铁矿";
        var parsed=gather(sample,ChatWorkOrder.Kind.MINE_IRON);
        assertEquals(ChatWorkOrder.BOT_FEET,parsed.areaOrMarker());
        assertEquals(ChatWorkOrder.Location.BOT_FEET,parsed.location());
        assertTrue(ChatWorkOrder.readyToStart(parsed).missing().isEmpty());
        var prior=ChatWorkOrder.parse("周禾 去东矿区挖钻石，挖到12颗就停，放进主仓库",names).orElseThrow();
        var address=Mentions.address("周禾 "+sample,names.keySet());
        assertEquals(Set.of("周禾"),address.names());
        var revised=ChatWorkOrder.revise(prior,address.body()).orElseThrow();
        assertEquals(List.of(bot),revised.workers()); assertEquals(ChatWorkOrder.Kind.MINE_IRON,revised.kind());
        assertEquals(ChatWorkOrder.BOT_FEET,revised.areaOrMarker());
        intakeExecutor(revised.kind(),"WorkAssignments");
        calls("fabric/ChatOrderIntake","canAsk","core/ChatWorkOrder","gathering");
        field("fabric/WorkAssignments","resourceBlock","net/minecraft/block/Blocks","IRON_ORE");
        field("fabric/WorkAssignments","resourceBlock","net/minecraft/block/Blocks","DEEPSLATE_IRON_ORE");
        field("fabric/WorkAssignments","resourceItem","net/minecraft/item/Items","RAW_IRON");
        calls("fabric/WorkAssignments","ready","fabric/WorkAssignments","safeCut");
        assertTrue(ChatOrderProposal.eligible("周禾 "+sample,names));
        assertEquals(parsed,ChatOrderProposal.fallback("周禾 "+sample,names).orElseThrow());
        assertEquals(parsed,ChatOrderProposal.accept("周禾 "+sample,names,
                "{\"target\":\"周禾\",\"intent\":\"MINE_IRON\",\"site\":\"@bot_feet\"}").orElseThrow());
        assertTrue(ChatOrderProposal.accept("周禾 "+sample,names,
                "{\"target\":\"周禾\",\"intent\":\"MINE_DIAMONDS\",\"site\":\"@bot_feet\"}").isEmpty());
    }
    @ParameterizedTest @ValueSource(strings={"去砍点木头","把周围的树砍了"})
    void row02WoodGatherer(String sample) throws Exception { gather(sample,ChatWorkOrder.Kind.COLLECT_WOOD); }
    @ParameterizedTest @CsvSource({"在旁边开块地种小麦,种地,小麦","把成熟的麦子收了,收割,harvest:小麦"})
    void row03Farmer(String sample,String verb,String variant) throws Exception {
        var parsed=profession(sample,verb,FARMER,"FarmProfession");
        assertEquals(1,parsed.quantity()); assertEquals(variant,ProfessionOrderText.farmVariant(parsed.verb(),parsed.variant()));
        var operation=FarmingPolicy.parse(variant).orElseThrow();
        assertEquals(List.of(FarmingPolicy.Crop.WHEAT),operation.crops());
        assertEquals(verb.equals("收割")?FarmingPolicy.Mode.HARVEST:FarmingPolicy.Mode.FULL,operation.mode());
        calls("fabric/ProfessionActions","supports","fabric/FarmProfession","supports");
    }
    @Test void row04Shepherd() throws Exception {
        var parsed=profession("帮我给附近的羊剪羊毛","剪羊毛",SHEPHERD,"AnimalProfessions");
        assertEquals("附近",parsed.site()); assertTrue(ProfessionOrderText.supportsHusbandry(parsed.variant()));
    }
    @Test void row04FeedCattleAndSheep() throws Exception {
        var parsed=profession("喂一下牛和羊","喂养",SHEPHERD,"AnimalProfessions");
        assertEquals("",parsed.site()); assertEquals(2,parsed.quantity()); assertEquals("牛和羊",parsed.variant());
        String mode=ProfessionOrderText.animalVariant(parsed.verb(),parsed.variant());
        assertEquals("feed:牛和羊",mode); assertTrue(ProfessionOrderText.supportsHusbandry(mode));
        assertEquals("feed:牛",ProfessionOrderText.husbandryStep(mode,0));
        assertEquals("feed:羊",ProfessionOrderText.husbandryStep(mode,1));
        calls("fabric/ProfessionActions","choose","core/ProfessionOrderText","husbandryStep");
        calls("fabric/AnimalProfessions","choose","fabric/AnimalProfessions","husbandry");
        calls("fabric/AnimalProfessions","husbandry","fabric/AnimalProfessions","feedAnimal");
        calls("fabric/AnimalProfessions","feedAnimal","fabric/AnimalProfessions","feedingAllowed");
        calls("fabric/AnimalProfessions","feedAnimal","net/minecraft/server/network/ServerPlayerEntity","interact");
    }
    @Test void row05Fisherman() throws Exception {
        var parsed=profession("帮我钓几条鱼","钓鱼",FISHERMAN,"AnimalProfessions");
        assertEquals("fish",parsed.variant()); assertEquals(1,parsed.quantity());
    }
    @Test void row05FishermanAtRiver() throws Exception {
        var parsed=profession("去河边钓鱼","钓鱼",FISHERMAN,"AnimalProfessions");
        assertEquals("河边",parsed.site()); assertEquals("",parsed.variant());
        assertEquals(0,parsed.quantity()); // existing bounded-count clarification precedes execution
        calls("fabric/AnimalProfessions","choose","fabric/AnimalProfessions","fish");
    }
    @Test void row06Toolsmith() throws Exception {
        var parsed=profession("给我整一把铁镐","加工",TOOLSMITH,"CraftProfessions");
        assertEquals("铁镐",parsed.variant()); assertEquals(1,parsed.quantity());
        assertEquals(TOOLSMITH,recipeProfession(parsed.variant()));
        assertNotEquals(WEAPONSMITH,recipeProfession(parsed.variant()));
    }
    @Test void row06SmeltAllInventoryRawIron() throws Exception {
        var parsed=profession("把包里的粗铁全烧成铁锭","烧炼",TOOLSMITH,"CraftProfessions");
        assertTrue(parsed.allInventory()); assertEquals(0,parsed.quantity());
        assertEquals(ProfessionOrderText.SMELT_IRON,parsed.variant()); assertEquals("",parsed.site());
        assertEquals(2304,ProfessionActions.quantityLimit(parsed.variant()));
        assertEquals(64,ProfessionActions.quantityLimit("铁镐"));
        calls("fabric/ProfessionActions","handle","core/ProfessionOrderText$Request","allInventory");
        calls("fabric/ProfessionActions","handle","fabric/SmeltingProfession","inventoryQuantity");
        calls("fabric/ProfessionActions","handle","fabric/ProfessionActions","planAt");
        calls("fabric/CraftProfessions","choose","fabric/SmeltingProfession","choose");
        calls("fabric/SmeltingProfession","inventoryQuantity","net/minecraft/item/ItemStack","getCount");
        field("fabric/SmeltingProfession","inventoryQuantity","net/minecraft/item/Items","RAW_IRON");
        field("fabric/SmeltingProfession","choose","net/minecraft/item/Items","IRON_INGOT");
        calls("fabric/SmeltingProfession","choose","net/minecraft/recipe/RecipeManager","getFirstMatch");
        calls("fabric/SmeltingProfession","choose","net/minecraft/item/ItemStack","split");
        calls("fabric/SmeltingProfession","choose","net/minecraft/entity/player/PlayerInventory","insertStack");
        calls("fabric/SmeltingProfession","allowed","fabric/WorkWalk","loaded");
        calls("fabric/SmeltingProfession","allowed","fabric/LandAuthority","mayWork");
    }
    @ParameterizedTest @ValueSource(strings={"在这里建一栋平原小屋","帮我把这栋房盖完"})
    void row07Builder(String sample) throws Exception {
        var addressField=ConstructionChatOrders.class.getDeclaredField("ADDRESS"); addressField.setAccessible(true);
        var addressed=((java.util.regex.Pattern)addressField.get(null)).matcher("@周禾 "+sample);
        assertTrue(addressed.matches()); assertEquals("周禾",addressed.group(1)); assertEquals(sample,addressed.group(2));
        var parser=ConstructionChatOrders.class.getDeclaredMethod("isBlueprintSpeech",String.class); parser.setAccessible(true);
        assertTrue((boolean)parser.invoke(null,addressed.group(2)));
        assertTrue(ProfessionOrderText.read("@周禾 "+sample).isEmpty());
        assertTrue(ChatWorkOrder.parse("周禾 "+sample,names).isEmpty());
        calls("fabric/ConstructionChatOrders","handle","fabric/ConstructionChatOrders","isBlueprintSpeech");
        calls("fabric/ConstructionChatOrders","handle","fabric/ConstructionChatOrders","blueprint");
        calls("fabric/ConstructionChatOrders","blueprint","fabric/ConstructionWork","foremanContract");
        field("fabric/ConstructionWork","foremanContract","core/BotOccupation$Profession","BUILDER");
        calls("fabric/ConstructionChatOrders","blueprint","fabric/BlueprintProjects","plan");
        calls("fabric/SocietyBotsMod","onInitialize","fabric/ConstructionChatOrders","handle");
    }
    @Test void builderDoesNotTreatCompletionQuestionsOrNegationsAsOrders() throws Exception {
        var parser=ConstructionChatOrders.class.getDeclaredMethod("isBlueprintSpeech",String.class); parser.setAccessible(true);
        for(String sample:List.of("不要帮我把这栋房盖完","帮我把这栋房盖完？","怎么把这栋房盖完"))
            assertFalse((boolean)parser.invoke(null,sample),sample);
    }
    @Test void row08TransporterRecognizesDestinationAndRequestsMissingCargo() throws Exception {
        var parsed=profession("把这边箱子的东西搬到一号仓库","搬运",TRANSPORTER,"LogisticsProfessions");
        assertEquals("这边箱子",parsed.site()); assertEquals("一号仓库",parsed.destination());
        assertEquals(0,parsed.quantity()); assertEquals("",parsed.variant());
        assertTrue(code("fabric/ProfessionActions","handle").stream()
                .filter(i->i instanceof org.objectweb.asm.tree.InvokeDynamicInsnNode)
                .map(i->(org.objectweb.asm.tree.InvokeDynamicInsnNode)i).flatMap(i->Arrays.stream(i.bsmArgs))
                .anyMatch(arg->arg instanceof String text && text.contains("要搬哪种物品、多少件")));
    }
    @Test void row08SellOreAtShopUsesExistingAtom() throws Exception {
        String sample="把矿石拿去商店卖了";
        var parsed=ProfessionOrderText.read("@周禾 "+sample).orElseThrow();
        assertEquals("周禾",parsed.bot()); assertEquals("卖货",parsed.verb());
        assertEquals("矿石",parsed.variant()); assertEquals("商店",parsed.destination()); assertFalse(parsed.allInventory());
        assertTrue(ChatWorkOrder.parse("周禾 "+sample,names).isEmpty());
        calls("fabric/SocietyBotsMod","onInitialize","fabric/ProfessionActions","handle");
        calls("fabric/ProfessionActions","handle","fabric/IndependentAutonomy","requestSale");
        field("fabric/IndependentAutonomy","requestSale","core/SurvivalSkills$Skill","SELL_AT_SHOP");
        calls("fabric/IndependentAutonomy","requestSale","fabric/IndependentAutonomy","beginSkill");
        calls("fabric/IndependentAutonomy","requestSale","fabric/IndependentAutonomy","playerOrder");
        calls("fabric/IndependentAutonomy","requestSale","fabric/StaffEconomy$Snapshot","civilianWork");
        calls("fabric/IndependentAutonomy","preempted","fabric/IndependentAutonomy","saleAuthorized");
        calls("fabric/IndependentAutonomy","saleAuthorized","fabric/StaffEconomy$Snapshot","civilianWork");
        calls("fabric/IndependentAutonomy","saleAuthorized","fabric/StaffEconomy$SignedWorker","contract");
        calls("fabric/IndependentAutonomy","plan","fabric/IndependentAutonomy","considerMarket");
        calls("fabric/IndependentAutonomy","considerMarket","fabric/WorldCounters","nearbySurvivalShopStand");
        calls("fabric/IndependentAutonomy","sell","core/ShopOutputSale","sell");
    }
    @Test void row09HouseholdStewardStatusQuery() throws Exception {
        String sample="轻量工人有没有缺粮？";
        var address=Mentions.address("周禾 "+sample,names.keySet());
        assertEquals(Set.of("周禾"),address.names()); assertTrue(ProfessionOrderText.asksLightWorkerStatus(address.body()));
        assertTrue(ProfessionOrderText.read("@周禾 "+sample).isEmpty()); // query must not become a work mutation
        calls("fabric/SocietyBotsMod","onInitialize","core/ProfessionOrderText","asksLightWorkerStatus");
        field("fabric/SocietyBotsMod","onInitialize","core/StaffTables$Seat","STEWARD");
        calls("fabric/SocietyBotsMod","onInitialize","militia/LightUnitEconomy","directReport");
    }
    @Test void row09StewardDispatchesIdleOwnedLightWorkersToEastFarm() throws Exception {
        String sample="把闲着的轻量工人派去东农田";
        var parsed=ProfessionOrderText.read("@周禾 "+sample).orElseThrow();
        assertEquals("周禾",parsed.bot()); assertEquals("派工",parsed.verb());
        assertEquals("闲着的轻量工人",parsed.variant()); assertEquals("东农田",parsed.destination());
        assertEquals(LightTaskOrders.Task.FARM,ProfessionOrderText.stewardTask(parsed).orElseThrow());
        assertTrue(ChatWorkOrder.parse("周禾 "+sample,names).isEmpty());
        calls("fabric/ProfessionActions","handle","fabric/ProfessionActions","dispatchLightWorkers");
        calls("fabric/ProfessionActions","dispatchLightWorkers","fabric/ManagedEmployees","leader");
        field("fabric/ProfessionActions","dispatchLightWorkers","core/BotOccupation$Profession","HOUSEHOLD_STEWARD");
        calls("fabric/ProfessionActions","dispatchLightWorkers","fabric/ProfessionActions","member");
        calls("fabric/ProfessionActions","dispatchLightWorkers","fabric/WorkSites","get");
        calls("fabric/ProfessionActions","dispatchLightWorkers","core/ProfessionOrderText","stewardTask");
        calls("fabric/ProfessionActions","dispatchLightWorkers","militia/LightStewardDispatch","dispatch");
        calls("militia/LightStewardDispatch","dispatch","militia/LightStewardDispatch","eligible");
        calls("militia/LightStewardDispatch","dispatch","militia/LightUnitEntity","idleForOwnerTask");
        calls("militia/LightStewardDispatch","dispatch","militia/LightUnitEntity","assignOwnerTask");
        calls("militia/LightUnitEntity","assignOwnerTask","core/LightTaskOrders$State","assign");
        field("militia/LightUnitEntity","assignOwnerTask","militia/WorkerWork$Kind","FARM");
    }
    @Test void row10OfficerClearsNamedHostileSite() throws Exception {
        var parsed=ChatWorkOrder.parse("周禾 去清理敌对据点东岗",names).orElseThrow();
        assertEquals(ChatWorkOrder.Kind.CLEAR,parsed.kind()); assertEquals("东岗",parsed.areaOrMarker());
        assertEquals(ChatWorkOrder.SiteKind.HOSTILE_SITE,parsed.siteKind()); assertEquals(List.of(bot),parsed.workers());
        intakeExecutor(parsed.kind(),"MilitaryWork");
        calls("fabric/ChatOrderIntake","canAsk","core/StaffTables$Tables","military");
    }
    @ParameterizedTest @CsvSource({"全军 跟随,FOLLOW","全军 坚守,HOLD","全军 冲锋,CHARGE","全军 撤退,WITHDRAW"})
    void row10MilitaryGroupOrders(String sample,QuickWarOrder.Action action) throws Exception {
        var parsed=QuickWarOrder.parse(sample).orElseThrow();
        assertEquals(QuickWarOrder.Target.ALL,parsed.target()); assertEquals(action,parsed.action());
        calls("fabric/QuickWarOrders","handle","core/QuickWarOrder","parse");
        calls("fabric/QuickWarOrders","handle","fabric/QuickWarOrders","dispatch");
        field("fabric/QuickWarOrders","dispatch","core/BotOccupation$Profession","OFFICER");
        calls("fabric/QuickWarOrders","dispatch","fabric/QuickWarOrders","change");
    }
    @Test void row10VerbatimSlashListExpandsToMilitaryGroupOrders() throws Exception {
        String sample="全军 跟随 / 坚守 / 冲锋 / 撤退";
        var actions=List.of(QuickWarOrder.Action.FOLLOW,QuickWarOrder.Action.HOLD,QuickWarOrder.Action.CHARGE,QuickWarOrder.Action.WITHDRAW);
        var alternatives=sample.substring("全军 ".length()).split(" / ");
        assertEquals(actions.size(),alternatives.length);
        for(int i=0;i<alternatives.length;i++) row10MilitaryGroupOrders("全军 "+alternatives[i],actions.get(i));
    }
    @ParameterizedTest @ValueSource(strings={"给我挖尽可能多的钻石","去砍点木头"})
    void missingLocationStartsAtSafeHomeOrSelfWithoutAreaStall(String sample) throws Exception {
        var parsed=ChatWorkOrder.parse("周禾 "+sample,names).orElseThrow(); assertNull(parsed.areaOrMarker());
        var ready=ChatWorkOrder.readyToStart(parsed);
        assertTrue(ready.missing().isEmpty()); assertEquals(ChatWorkOrder.BOT_FEET,ready.areaOrMarker());
        assertEquals("home",ChatWorkOrder.defaultStart("home","self",p->true).orElseThrow());
        assertEquals("self",ChatWorkOrder.defaultStart(null,"self",p->true).orElseThrow());
        assertEquals("self",ChatWorkOrder.defaultStart("unsafe","self",p->p.equals("self")).orElseThrow());
        assertTrue(ChatWorkOrder.defaultStart("unsafe","unsafe",p->false).isEmpty());
        intakeExecutor(ready.kind(),"WorkAssignments");
        calls("fabric/ChatOrderIntake","dispatch","fabric/ChatOrderIntake","defaultStart");
        calls("fabric/ChatOrderIntake","defaultStart","fabric/ResidentCamp","safeHome");
        calls("fabric/ChatOrderIntake","defaultStart","core/ChatWorkOrder","defaultStart");
    }
    @Test void namedRevisionPreservesWorkerIntentQuotaAndDepot() throws Exception {
        var prior=ChatWorkOrder.parse("周禾 去东矿区挖钻石，挖到12颗就停，放进主仓库",names).orElseThrow();
        var address=Mentions.address("周禾 从你脚下开始挖",names.keySet());
        assertEquals(Set.of("周禾"),address.names());
        var revised=ChatWorkOrder.revise(prior,address.body()).orElseThrow();
        assertEquals(prior.workers(),revised.workers()); assertEquals(prior.kind(),revised.kind());
        assertEquals(12,revised.quota()); assertEquals("主仓库",revised.warehouse());
        assertEquals(ChatWorkOrder.BOT_FEET,revised.areaOrMarker()); intakeExecutor(revised.kind(),"WorkAssignments");
        calls("fabric/ChatOrderIntake","handle","core/ChatWorkOrder","revise");
        calls("fabric/ChatOrderIntake","handle","fabric/ChatOrderIntake$Pending","code");
    }
    @Test void objectlessNamedFirstTurnRemainsUnresolvedWhileRevisionPreservesItsResource() {
        String first="周禾 从你脚下挖";
        assertTrue(ChatWorkOrder.parse(first,names).isEmpty()); assertFalse(ChatOrderProposal.eligible(first,names));
        assertTrue(ChatOrderProposal.fallback(first,names).isEmpty());
        assertTrue(ChatOrderProposal.accept(first,names,"{\"target\":\"周禾\",\"intent\":\"MINE_DIAMONDS\",\"site\":\"@bot_feet\"}").isEmpty());
        var body=Mentions.address(first,names.keySet()).body();
        for(String sample:List.of("给我挖尽可能多的钻石","去砍点木头")) {
            var prior=ChatWorkOrder.parse("周禾 "+sample,names).orElseThrow();
            var revised=ChatWorkOrder.revise(prior,body).orElseThrow();
            assertEquals(prior.kind(),revised.kind()); assertEquals(ChatWorkOrder.BOT_FEET,revised.areaOrMarker());
        }
    }
    @ParameterizedTest @ValueSource(strings={"不要在旁边开块地种小麦","如果帮我给附近的羊剪羊毛","怎么给我整一把铁镐？","「把这边箱子的东西搬到一号仓库」"})
    void naturalProfessionRulesDoNotTurnNegationsQuestionsOrQuotesIntoOrders(String sample) {
        assertTrue(ProfessionOrderText.read("@周禾 "+sample).isEmpty());
    }
    @ParameterizedTest @ValueSource(strings={"不要喂牛和羊","要不要把粗铁烧成铁锭？","不要喂一下牛和羊",
            "喂一下牛和羊？","「喂一下牛和羊」","不要把包里的粗铁全烧成铁锭","把包里的粗铁全烧成铁锭？",
            "「把包里的粗铁全烧成铁锭」","不要把矿石拿去商店卖了","把矿石拿去商店卖了？","「把矿石拿去商店卖了」",
            "不要把闲着的轻量工人派去东农田","把闲着的轻量工人派去东农田？","「把闲着的轻量工人派去东农田」",
            "不要从你脚下开始挖铁矿","从你脚下开始挖铁矿？","「从你脚下开始挖铁矿」"})
    void newMatrixFormsRejectNegationsQuestionsAndQuotes(String sample) {
        assertTrue(ProfessionOrderText.read("@周禾 "+sample).isEmpty());
        assertTrue(ChatWorkOrder.parse("周禾 "+sample,names).isEmpty());
        assertFalse(ChatOrderProposal.eligible("周禾 "+sample,names));
        var prior=ChatWorkOrder.parse("周禾 给我挖尽可能多的钻石",names).orElseThrow();
        assertTrue(ChatWorkOrder.revise(prior,sample).isEmpty());
    }
    @Test void newWorkFormsCannotBypassRejectionThroughModelFallback() throws Exception {
        calls("fabric/SocietyBotsMod","requestChatOrder","core/OrderLanguage","unsafeRequest");
    }
}
