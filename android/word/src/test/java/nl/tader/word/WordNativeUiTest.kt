package nl.tader.word
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.*
import android.text.Spanned
import android.text.style.*
import android.view.*
import android.widget.*
import nl.tader.toolkit.*
import nl.tader.bridge.Engine
import org.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
@Implements(value=Engine::class,isInAndroidSdk=false)
class WordUiEngineShadow {
 companion object {val calls=mutableListOf<String>();var documents=JSONArray();var failSave=false}
 @Implementation fun call(request:JSONObject,done:(Any?)->Unit,fail:(String)->Unit){
  val op=request.optString("op");calls+=op
  if(op=="save"&&failSave){Handler(Looper.getMainLooper()).post{fail("Synthetic save failure")};return}
  val value:Any=when(op){
   "system_list"->JSONArray().put(JSONObject().put("key","folder:test").put("kind","folder").put("name","User folder").put("parent","")).apply{for(i in 0 until documents.length())put(documents.getJSONObject(i))}
   "office_agenda_sets"->JSONArray()
   "office_calendar_view"->JSONObject().put("documentId",1).put("entries",JSONArray().put(JSONObject().put("id","event").put("title","User event").put("date",java.time.LocalDate.now().toString()).put("time","09:00"))).put("sources",JSONArray()).put("commands",JSONArray())
   "get"->(0 until documents.length()).map{documents.getJSONObject(it).getJSONObject("document")}.firstOrNull{it.getLong("id")==request.getLong("id")}?:JSONObject()
   "save"->JSONObject().put("id",request.optLong("id",1)).put("title",request.optString("title"))
   else->JSONObject()
  }
  Handler(Looper.getMainLooper()).post{done(value)}
 }
}
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[27],shadows=[WordUiEngineShadow::class],instrumentedPackages=["nl.tader.bridge"])
class WordNativeUiTest {
 private lateinit var activity:EpocActivity
 private lateinit var host:Host
 private class Host(override val activity:EpocActivity):EpocHost {var actions=listOf<EpocCommand>();var opened:EpocApp?=null;override fun commands(items:List<EpocCommand>){actions=items};override fun open(app:EpocApp){opened=app};override fun activate(name:String){};override fun forgetDocument(id:Long){};override fun commandMenu(){}}
 private fun all(v:View):List<View> = listOf(v)+(if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList())
 private fun idle()=Shadows.shadowOf(Looper.getMainLooper()).idle()
 private fun get(target:Any,name:String):Any?=target.javaClass.getDeclaredField(name).apply{isAccessible=true}.get(target)
 private fun command(id:String)=host.actions.single{it.id==id}
 @Before fun setup(){activity=Robolectric.buildActivity(EpocActivity::class.java).setup().visible().get();host=Host(activity);Ui.setLanguage(activity,"nl");UiStyle.set(activity,"light");WordUiEngineShadow.calls.clear();WordUiEngineShadow.documents=JSONArray();WordUiEngineShadow.failSave=false}
 @After fun finish(){PopupRegistry.active().reversed().forEach{it.dismiss()};activity.finish();idle();UiStyle.set(activity,"light")}
 private fun root()=WordApp(JSONObject().put("id",7).put("title","User title").put("body",JSONObject().put("text","User content"))).create(host)
 @Test fun newOpensBlankAfterSavingAndUntouchedNewDoesNotPersist(){
  activity.setContentView(root());idle();command("word.new").action();idle()
  assertTrue(WordUiEngineShadow.calls.contains("save"));assertNotNull(host.opened)
  assertNull(get(host.opened!!,"doc"))
  host.opened=null
  activity.setContentView(WordApp().create(host));idle();WordUiEngineShadow.calls.clear()
  command("word.new").action();idle()
  assertFalse(WordUiEngineShadow.calls.contains("save"));assertNotNull(host.opened)
 }
 @Test fun failedSaveKeepsCurrentEditor(){
  val current=root();activity.setContentView(current);idle();WordUiEngineShadow.failSave=true
  command("word.new").action();idle();assertNull(host.opened);assertTrue(current.isAttachedToWindow)
 }
 @Test fun openFiltersDocumentsAndLoadsSelectedId(){
  activity.setContentView(root());idle()
  val doc=JSONObject().put("id",99).put("kind","word").put("title","Chosen").put("body",JSONObject())
  WordUiEngineShadow.documents=JSONArray().put(JSONObject().put("kind","document").put("name","Chosen").put("parent","folder:test").put("document",doc))
  command("word.open").action();idle()
  val chooser=PopupRegistry.active().last() as android.app.AlertDialog
  assertTrue(chooser.listView.adapter.getItem(0).toString().contains("User folder"))
  chooser.listView.performItemClick(null,0,0);idle()
  assertEquals(99L,(get(host.opened!!,"doc") as JSONObject).getLong("id"))
 }
 @Test fun htmlCommandsUseSystemDocumentPickerAndAllowCancellation(){
  root()
  command("word.import.html").action()
  val open=Shadows.shadowOf(activity).nextStartedActivity
  assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT,open.action)
  assertEquals("text/html",open.type)
  assertTrue(OfficeFilePicker.result(7194,android.app.Activity.RESULT_CANCELED,null))
  command("word.export.html").action()
  val create=Shadows.shadowOf(activity).nextStartedActivity
  assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT,create.action)
  assertEquals("text/html",create.type)
  assertEquals("User title.html",create.getStringExtra(android.content.Intent.EXTRA_TITLE))
  assertTrue(OfficeFilePicker.result(7194,android.app.Activity.RESULT_CANCELED,null))
  command("word.import.markdown").action()
  assertEquals("text/markdown",Shadows.shadowOf(activity).nextStartedActivity.type)
  assertTrue(OfficeFilePicker.result(7194,android.app.Activity.RESULT_CANCELED,null))
  command("word.export.markdown").action();idle()
  val deadline=System.currentTimeMillis()+5000
  var markdown:android.content.Intent?=null
  while(markdown==null&&System.currentTimeMillis()<deadline){Thread.sleep(20);idle();markdown=Shadows.shadowOf(activity).nextStartedActivity}
  assertNotNull(markdown);assertEquals("text/markdown",markdown!!.type)
  assertEquals("User title.md",markdown.getStringExtra(android.content.Intent.EXTRA_TITLE))
  assertTrue(OfficeFilePicker.result(7194,android.app.Activity.RESULT_CANCELED,null))
  command("word.export.pdf").action()
  val pdf=Shadows.shadowOf(activity).nextStartedActivity
  assertEquals("application/pdf",pdf.type)
  assertEquals("User title.pdf",pdf.getStringExtra(android.content.Intent.EXTRA_TITLE))
  assertTrue(OfficeFilePicker.result(7194,android.app.Activity.RESULT_CANCELED,null))
 }
 @Test fun htmlImportCreatesANewDocumentAndExportWritesTheCurrentText(){
  root();val imported=java.io.File(activity.cacheDir,"import-test.html").apply{writeText("<p>Nieuw <strong>document</strong></p>")}
  command("word.import.html").action();Shadows.shadowOf(activity).nextStartedActivity
  OfficeFilePicker.result(7194,android.app.Activity.RESULT_OK,android.content.Intent().setData(android.net.Uri.fromFile(imported)))
  val deadline=System.currentTimeMillis()+5000
  while(host.opened==null&&System.currentTimeMillis()<deadline){Thread.sleep(20);idle()}
  val doc=get(host.opened!!,"doc") as JSONObject
  assertNotEquals(7L,doc.getLong("id"));assertEquals("Nieuw document",doc.getJSONObject("body").getString("text"))
  val destination=java.io.File(activity.cacheDir,"export-test.html").apply{delete()}
  command("word.export.html").action();Shadows.shadowOf(activity).nextStartedActivity
  OfficeFilePicker.result(7194,android.app.Activity.RESULT_OK,android.content.Intent().setData(android.net.Uri.fromFile(destination)))
  while((!destination.exists()||!destination.readText().contains("User content"))&&System.currentTimeMillis()<deadline){Thread.sleep(20);idle()}
  assertTrue(destination.readText().contains("User content"))
 }
 @Test fun markdownImportAndExportUseDocumentContents(){
  root();val imported=java.io.File(activity.cacheDir,"import-test.md").apply{writeText("Nieuw **document**")}
  command("word.import.markdown").action();Shadows.shadowOf(activity).nextStartedActivity
  OfficeFilePicker.result(7194,android.app.Activity.RESULT_OK,android.content.Intent().setData(android.net.Uri.fromFile(imported)))
  val deadline=System.currentTimeMillis()+5000
  while(host.opened==null&&System.currentTimeMillis()<deadline){Thread.sleep(20);idle()}
  val doc=get(host.opened!!,"doc") as JSONObject
  assertNotEquals(7L,doc.getLong("id"));assertEquals("Nieuw document",doc.getJSONObject("body").getString("text"))
  val destination=java.io.File(activity.cacheDir,"export-test.md").apply{delete()}
  command("word.export.markdown").action()
  var intent:android.content.Intent?=null
  while(intent==null&&System.currentTimeMillis()<deadline){Thread.sleep(20);idle();intent=Shadows.shadowOf(activity).nextStartedActivity}
  assertNotNull(intent)
  OfficeFilePicker.result(7194,android.app.Activity.RESULT_OK,android.content.Intent().setData(android.net.Uri.fromFile(destination)))
  while((!destination.exists()||!destination.readText().contains("User content"))&&System.currentTimeMillis()<deadline){Thread.sleep(20);idle()}
  assertTrue(destination.readText().contains("User content"))
 }
 @Test fun everyFormatSelectorUsesRegisteredCommandAndPlaceholdersAreMenuOnly(){
  val root=root();val controls=all(root).filter{(it.tag as?EpocCommand)?.id?.startsWith("word.format.")==true}
  assertEquals(9,controls.size);controls.forEach{assertSame(command((it.tag as EpocCommand).id),it.tag)}
  assertTrue(host.actions.filter{it.id.startsWith("word.format.")}.all{it.group in listOf("Tekst","Alinea")})
  assertTrue(command("word.format.align").menuPath.isEmpty())
  for(id in listOf("word.spelling","word.image","word.chart","word.print")){assertFalse(command(id).enabled);assertFalse(all(root).any{(it.tag as?EpocCommand)?.id==id})}
  assertEquals(listOf("word.save","word.find"),(root as EpocShell).railCommands.map{it.id});root.railCommands.forEach{assertSame(command(it.id),it)}
 }
 @Test fun menuAndToolbarFormattingShareActionAndLiveCheckedState(){
  val root=root();val editor=all(root).filterIsInstance<EditText>().single();editor.setSelection(0,4)
  val button=all(root).single{(it.tag as?EpocCommand)?.id=="word.format.bold"};button.performClick()
  assertTrue(command("word.format.bold").checkedNow!!());assertEquals(0,editor.selectionStart);assertEquals(4,editor.selectionEnd)
  command("word.format.bold").action();assertFalse(command("word.format.bold").checkedNow!!())
  command("word.format.font").action();val dialog=PopupRegistry.active().last() as android.app.AlertDialog
  dialog.listView.performItemClick(null,1,1);assertEquals("sans-serif",editor.text.getSpans(0,4,TypefaceSpan::class.java).last().family)
 }
 @Test fun liveThemeKeepsTextSpansSelectionAndScrollWithoutSaving(){
  val root=root();activity.setContentView(root);idle();val editor=all(root).filterIsInstance<EditText>().single();editor.setSelection(1,5)
  val span=ForegroundColorSpan(Color.MAGENTA);editor.text.setSpan(span,0,4,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);val before=WordUiEngineShadow.calls.toList();val scroll=editor.scrollY
  for(style in listOf("light","dark")){UiStyle.set(activity,style);assertEquals("User content",editor.text.toString());assertEquals(1,editor.selectionStart);assertEquals(5,editor.selectionEnd);assertEquals(scroll,editor.scrollY);assertEquals(Color.MAGENTA,span.foregroundColor);assertTrue(editor.text.getSpans(0,4,ForegroundColorSpan::class.java).contains(span));assertEquals(UiStyle.current().ink,editor.currentTextColor);assertEquals(before,WordUiEngineShadow.calls)}
 }
 @Test fun untouchedNewDocumentIsNeverPersisted(){
  val root=WordApp().create(host);activity.setContentView(root);idle()
  (all(root).filterIsInstance<SyncFlushProvider>().single()).flushForSync();idle()
  activity.setContentView(View(activity));idle()
  assertFalse(WordUiEngineShadow.calls.contains("save"))
 }
 @Test fun newDocumentIsCreatedOnTypingOrExplicitSave(){
  val typed=WordApp().create(host);activity.setContentView(typed);idle()
  all(typed).filterIsInstance<EditText>().single().append("x");activity.setContentView(View(activity));idle()
  assertTrue(WordUiEngineShadow.calls.contains("save"))
  WordUiEngineShadow.calls.clear()
  val saved=WordApp().create(host);activity.setContentView(saved);idle();command("word.save").action();idle()
  assertTrue(WordUiEngineShadow.calls.contains("save"))
 }
 @Test fun openedDocumentStillSavesOnLeave(){
  val root=root();activity.setContentView(root);idle();activity.setContentView(View(activity));idle()
  assertTrue(WordUiEngineShadow.calls.contains("save"))
 }
 @Test fun persistenceRule(){
  assertFalse(WordPersistence.shouldSave(stored=false,dirty=false,user=false))
  assertTrue(WordPersistence.shouldSave(stored=false,dirty=true,user=false))
  assertTrue(WordPersistence.shouldSave(stored=false,dirty=false,user=true))
  assertTrue(WordPersistence.shouldSave(stored=true,dirty=false,user=false))
 }
}
