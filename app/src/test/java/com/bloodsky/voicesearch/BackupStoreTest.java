package com.bloodsky.voicesearch;
import org.junit.Test;
import static org.junit.Assert.*;
public class BackupStoreTest {
 @Test public void acceptsOnlyRecognizedFiles(){
  String hash="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
  assertTrue(BackupStore.allowed("settings.json"));
  assertTrue(BackupStore.allowed("passages.json"));
  assertTrue(BackupStore.allowed("exam-bank-update.zip"));
  assertTrue(BackupStore.allowed("original-pdfs/"+hash+".pdf"));
  assertTrue(BackupStore.allowed("original-images/"+hash+".pdf.img"));
  assertFalse(BackupStore.allowed("../settings.json"));
  assertFalse(BackupStore.allowed("original-pdfs/../../settings.json"));
  assertFalse(BackupStore.allowed("/settings.json"));
  assertFalse(BackupStore.allowed("shared_prefs/voice_settings.xml"));
 }
 @Test public void rejectsOversizedInput() throws Exception {
  try {
   BackupStore.transfer(new java.io.ByteArrayInputStream(new byte[8]),new java.io.ByteArrayOutputStream(),7);
   fail("Oversized input accepted");
  } catch(java.io.IOException expected) {}
 }
}
