package dev.societybots.fabric;

import dev.societybots.core.LordEconomy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class TributeMandateTest {
 enum Outcome { PAID, INSUFFICIENT, NOT_FOUND, CONFLICT, DENIED, UNAVAILABLE, FUTURE_OUTCOME }
 @BeforeAll static void version(){SharedConstants.createGameVersion();}
 @ParameterizedTest @CsvSource({"PAID,PAID","INSUFFICIENT,DECLINED","NOT_FOUND,NOT_FOUND","CONFLICT,DECLINED","DENIED,DECLINED","UNAVAILABLE,UNKNOWN","FUTURE_OUTCOME,UNKNOWN"})
 void bankOutcomesMapWithoutTurningUncertaintyIntoPermissionToPost(Outcome outcome,LordEconomy.Receipt expected){
  assertEquals(expected,TributeMandate.mapReceipt(outcome));
 }
 @Test void absentAndNonEnumResultsAreUnknown(){
  assertEquals(LordEconomy.Receipt.UNKNOWN,TributeMandate.mapReceipt(null));
  assertEquals(LordEconomy.Receipt.UNKNOWN,TributeMandate.mapReceipt("PAID"));
 }
 @Test void finiteGrantRemainsValidForSettlementAfterTheEarningPeriod(){
  var m=LordEconomy.pledge(UUID.randomUUID(),UUID.randomUUID(),10,24000,3);
  assertEquals(24203,TributeMandate.expires(m));
 }
 @Test void actualLordBusinessNbtKeepsBothBoundariesAcrossDiskRestart(@TempDir Path data)throws Exception{
  var root=mandate();var id=root.getList("tributeIntents",10).getCompound(0).getUuid("id");
  var snapshots=new NbtList();snapshots.add(snapshot(id,3,"100.25"));snapshots.add(snapshot(id,24003,"160.75"));root.put("tributeSnapshots",snapshots);
  var state=LordBusiness.read(root);state.markDirty();var file=data.resolve("societybots_lord_business.dat");state.save(file.toFile());
  assertTrue(Files.size(file)>0);
  var restored=LordBusiness.read(NbtIo.readCompressed(file.toFile()).getCompound("data")).writeNbt(new NbtCompound());
  assertEquals(root.get("tributeIntents"),restored.get("tributeIntents"));
  var actual=restored.getList("tributeSnapshots",10);assertEquals(2,actual.size());
  for(var sample:snapshots)assertTrue(actual.contains(sample));
 }
 @Test void legacyMissingSnapshotsStayMissingAndUnrelatedOrInvalidRowsAreRejected(){
  var root=mandate();assertTrue(LordBusiness.read(root).writeNbt(new NbtCompound()).getList("tributeSnapshots",10).isEmpty());
  var id=root.getList("tributeIntents",10).getCompound(0).getUuid("id");var rows=new NbtList();
  rows.add(snapshot(id,3,"100"));rows.add(snapshot(UUID.randomUUID(),24003,"200"));rows.add(snapshot(id,4,"200"));rows.add(snapshot(id,24003,"-1"));root.put("tributeSnapshots",rows);
  var actual=LordBusiness.read(root).writeNbt(new NbtCompound()).getList("tributeSnapshots",10);
  assertEquals(1,actual.size());assertEquals(snapshot(id,3,"100"),actual.getCompound(0));
 }
 private static NbtCompound mandate(){
  var row=new NbtCompound();row.putUuid("id",UUID.randomUUID());row.putUuid("vassal",UUID.randomUUID());row.putUuid("liege",UUID.randomUUID());
  row.putInt("rate",10);row.putLong("period",24000);row.putLong("started",3);row.putString("status","ACTIVE");
  var rows=new NbtList();rows.add(row);var root=new NbtCompound();root.put("tributeIntents",rows);return root;
 }
 private static NbtCompound snapshot(UUID id,long boundary,String balance){
  var row=new NbtCompound();row.putUuid("mandate",id);row.putLong("boundary",boundary);row.putString("balance",balance);return row;
 }
}
