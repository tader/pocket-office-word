package nl.tader.word

import android.app.AlertDialog
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.*
import android.text.*
import android.text.Annotation
import android.text.style.*
import android.view.*
import android.widget.*
import nl.tader.toolkit.*
import nl.tader.bridge.Engine
import org.json.*
import android.provider.OpenableColumns
import java.util.concurrent.Executors

private val WORD_FILE_WORKER=Executors.newSingleThreadExecutor()

/** Lazy create: a new document reaches the store only once the user typed in it or saved it explicitly (Ctrl+S).
 *  Leaving, detaching or a sync flush never persists an untouched new document. An opened document always saves. */
internal object WordPersistence { fun shouldSave(stored:Boolean,dirty:Boolean,user:Boolean)=stored||dirty||user }

class WordApp(private val doc:JSONObject?=null):EpocApp {
 override val name="Word"
 override fun create(host:EpocHost):View {
  val word=WordWorkspace(host,doc)
  host.commands(word.menuCommands())
  return host.shell(name,word,listOf(word.command("word.save"),word.command("word.find")),word)
 }
}

private class WordWorkspace(val host:EpocHost,doc:JSONObject?):LinearLayout(host.activity),FeedbackContextProvider,AgentContextProvider,AgentDocumentEditor,SyncFlushProvider,DocumentMetadataConsumer,EpocCommandProvider,EpocStatusProvider{
 override fun documentRenamed(id:Long,title:String){if(this.id==id){this.title=title;savedBaseline.put("title",title)}}
 override fun flushForSync(){save(explicit=true)}
 override fun agentContext():JSONObject {
  val start=minOf(editor.selectionStart.coerceAtLeast(0),editor.selectionEnd.coerceAtLeast(0));val end=maxOf(editor.selectionStart.coerceAtLeast(0),editor.selectionEnd.coerceAtLeast(0));val full=editor.text.toString();val selected=if(end>start)full.substring(start,end)else full
  return JSONObject().put("kind","document").put("label",title).put("refs",JSONObject().put("documentId",id)).put("excerpt",selected).put("localState",JSONObject().put("dirty",dirty).put("selectionStart",start).put("selectionEnd",end).put("editorSession",editorIdentity).put("snapshotHash",agentDocumentDigest(full)).put("snapshotComplete",selected.toByteArray(Charsets.UTF_8).size<=8192))
 }
 override fun validateAgentEdit(preview:JSONObject):String? {
  if(!isAttachedToWindow||preview.optString("operation")!="word.replace"||preview.optLong("documentId",Long.MIN_VALUE)!=id||preview.optString("editorSession")!=editorIdentity)return "Het oorspronkelijke document is niet meer actief."
  val full=editor.text.toString();val start=preview.optInt("start",-1);val end=preview.optInt("end",-1)
  if(preview.optString("snapshotHash")!=agentDocumentDigest(full)||start<0||end<start||end>full.length||full.substring(start,end)!=preview.optString("before"))return "Het document is gewijzigd; vraag een nieuw voorstel."
  return null
 }
 override fun applyAgentEdit(preview:JSONObject,done:(Boolean,String)->Unit){
  val error=validateAgentEdit(preview);if(error!=null){done(false,error);return}
  editor.text.replace(preview.getInt("start"),preview.getInt("end"),preview.getString("after"));editor.requestFocus()
  save(user=true,done={ok->done(ok,if(ok)"Wijziging opgeslagen." else "Opslaan mislukt; controleer het document.")})
 }
 override fun feedbackContext()=JSONObject().put("documentId",id).put("title",title).put("selectionStart",editor.selectionStart).put("selectionEnd",editor.selectionEnd).put("scrollY",editor.scrollY).put("dirty",dirty)

 private val commands by lazy { listOf(
  EpocCommand("Bewaren",id="word.save",shortcutKey=KeyEvent.KEYCODE_S,shortcutLabel="Ctrl+S"){save(explicit=true,user=true)},
  EpocCommand("Nieuw bestand",id="word.new",shortcutKey=KeyEvent.KEYCODE_N,shortcutLabel="Ctrl+N",enabledNow={!switching}){switchTo(null)},
  EpocCommand("Openen",id="word.open",shortcutKey=KeyEvent.KEYCODE_O,shortcutLabel="Ctrl+O",enabledNow={!switching}){openStored()},
  EpocCommand("HTML importeren…",id="word.import.html",menuPath=listOf("Meer")){importHtml()},
  EpocCommand("HTML exporteren…",id="word.export.html",menuPath=listOf("Meer")){exportHtml()},
  EpocCommand("Markdown importeren…",id="word.import.markdown",menuPath=listOf("Meer")){importMarkdown()},
  EpocCommand("Markdown exporteren…",id="word.export.markdown",menuPath=listOf("Meer")){exportMarkdown()},
  EpocCommand("PDF exporteren…",id="word.export.pdf",menuPath=listOf("Meer")){exportPdf()},
  EpocCommand("Alles selecteren",id="word.select-all",group="Bewerken",shortcutKey=KeyEvent.KEYCODE_A,shortcutLabel="Ctrl+A"){editor.selectAll()},
  EpocCommand("Zoeken…",id="word.find",group="Bewerken",menuPath=listOf("Zoeken"),shortcutKey=KeyEvent.KEYCODE_F,shortcutLabel="Ctrl+F"){find()},
  EpocCommand("Vet",id="word.format.bold",group="Tekst",shortcutKey=KeyEvent.KEYCODE_B,shortcutLabel="Ctrl+B",checkedNow={styleActive(Typeface.BOLD)}){toggleStyle(Typeface.BOLD)},
  EpocCommand("Cursief",id="word.format.italic",group="Tekst",shortcutKey=KeyEvent.KEYCODE_I,shortcutLabel="Ctrl+I",checkedNow={styleActive(Typeface.ITALIC)}){toggleStyle(Typeface.ITALIC)},
  EpocCommand("Onderstrepen",id="word.format.underline",group="Tekst",shortcutKey=KeyEvent.KEYCODE_U,shortcutLabel="Ctrl+U",checkedNow={underlineActive()}){underline()},
  EpocCommand("Lettertype",id="word.format.font",group="Tekst"){chooseFont()},
  EpocCommand("Lettergrootte",id="word.format.size",group="Tekst"){chooseSize()},
  EpocCommand("Alineakader",id="word.format.border",group="Alinea",checkedNow={val(a,b)=paragraphRange();editor.text.getSpans(a,b,WordBorder::class.java).isNotEmpty()}){chooseBorder()},
  EpocCommand("Uitlijning",id="word.format.align",group="Alinea"){chooseAlignment()},
  EpocCommand("Opsomming",id="word.format.bullets",group="Alinea",checkedNow={val(a,b)=paragraphRange();editor.text.getSpans(a,b,BulletSpan::class.java).isNotEmpty()}){bullets()},
  EpocCommand("Alineastijl",id="word.format.paragraph",group="Alinea"){chooseParagraph()},
  EpocCommand("Spelling",false,group="Extra",id="word.spelling"){},
  EpocCommand("Afbeelding",false,group="Invoegen",id="word.image"){},
  EpocCommand("Grafiek",false,group="Invoegen",id="word.chart"){},
  EpocCommand("Afdrukken",false,id="word.print"){}
 ) }
 private var switching=false
 private fun saveBeforeSwitch(finish:()->Unit){
  if(!stored&&!dirty){finish();return}
  save(explicit=true,done={ok->if(ok){if(dirty)saveBeforeSwitch(finish)else finish()}else switching=false})
 }
 private fun switchTo(document:JSONObject?){
  if(switching)return
  switching=true
  saveBeforeSwitch{
   if(isAttachedToWindow)host.open(WordApp(document))
   switching=false
  }
 }
 private fun openStored(){
  if(switching)return
  switching=true
  engine.call(JSONObject().put("op","system_list"),{value->
   switching=false
   if(!isAttachedToWindow)return@call
   val items=(value as JSONArray).let{a->(0 until a.length()).map{a.getJSONObject(it)}}
   fun path(key:String):String{
    val names=mutableListOf<String>();val seen=mutableSetOf<String>();var current=key
    while(current.isNotEmpty()&&seen.add(current)){val folder=items.firstOrNull{it.optString("key")==current}?:break;names.add(0,folder.optString("name"));current=folder.optString("parent")}
    return names.joinToString("/")
   }
   val choices=items.filter{it.optJSONObject("document")?.optString("kind")=="word"}.map{item->
    DocumentChoice(item.getJSONObject("document").getLong("id"),item.optString("name"),path(item.optString("parent")))
   }
   DocumentChooser.show(context,choices){selected->
    if(selected==id){editor.requestFocus();return@show}
    switching=true
    engine.call(JSONObject().put("op","get").put("id",selected),{loaded->
     switching=false
     if(!isAttachedToWindow)return@call
     val document=loaded as?JSONObject
     if(document?.optString("kind")!="word")host.error("Niet gevonden")else switchTo(document)
    },{message->switching=false;host.error(message)})
   }
  },{message->switching=false;host.error(message)})
 }
 override fun menuCommands()=commands
 fun command(id:String)=commands.single{it.id==id}
 override fun statusText():CharSequence=OfficeUpdates.status()
 private fun importHtml(){
  val launched=OfficeFilePicker.open(host.activity,"text/html"){uri->if(uri!=null)readDocument(uri,false)}
  if(!launched)host.error("Bestandskiezer openen is mislukt.")
 }
 private fun importMarkdown(){
  val launched=OfficeFilePicker.open(host.activity,"text/markdown"){uri->if(uri!=null)readDocument(uri,true)}
  if(!launched)host.error("Bestandskiezer openen is mislukt.")
 }
 private fun readDocument(uri:android.net.Uri,markdown:Boolean){
  val progress="word-import-${java.util.UUID.randomUUID()}"
  EpocNotifications.progress(context,progress,Ui.text(if(markdown)"Markdown importeren…" else "HTML importeren…"),app="Word")
  WORD_FILE_WORKER.execute{
   try{
    val resolver=host.activity.contentResolver
    val name=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null}?:"Import"
    val bytes=resolver.openInputStream(uri)?.use{input->
     val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
     while(true){val n=input.read(buffer);if(n<0)break;if(out.size()+n>10*1024*1024)throw IllegalArgumentException("too large");out.write(buffer,0,n)}
     out.toByteArray()
    }?:throw IllegalArgumentException("no input")
    val text=Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    val result=if(markdown)WordMarkdown.decode(text)else WordHtml.decode(text)
    val importedTitle=name.replace(Regex(if(markdown)"(?i)\\.(md|markdown)$" else "(?i)\\.html?$"),"").ifBlank{"Import"}
    handler.post{finishDocumentImport(progress,importedTitle,result,markdown)}
   }catch(_:Exception){handler.post{EpocNotifications.completeProgress(context,progress,"Word");host.error(if(markdown)"Markdown importeren is mislukt." else "HTML importeren is mislukt.")}}
  }
 }
 private fun finishDocumentImport(progress:String,importedTitle:String,result:WordHtml.Imported,markdown:Boolean){
  EpocNotifications.completeProgress(context,progress,"Word")
  if(result.unsupported){
   EpocDialogBuilder(context).titleUi(if(markdown)"Niet alle Markdown-opmaak wordt ondersteund" else "Niet alle HTML-opmaak wordt ondersteund")
    .messageUi("De tekst wordt geïmporteerd; sommige opmaak of onderdelen kunnen ontbreken.")
    .positiveUi("Importeren"){_,_->createImportedDocument(importedTitle,result.body)}.negativeUi("Annuleren",null).showUi()
  }else createImportedDocument(importedTitle,result.body)
 }
 private fun createImportedDocument(importedTitle:String,importedBody:JSONObject){
  val request=JSONObject().put("op","save").put("kind","word").put("id",Engine.nextId()).put("title",importedTitle).put("body",importedBody)
  engine.call(request,{value->
   val saved=value as JSONObject
   val document=JSONObject().put("id",saved.getLong("id")).put("kind","word").put("title",saved.getString("title")).put("body",importedBody)
   host.open(WordApp(document))
  },{host.error(it)})
 }
 private fun exportHtml(){
  val snapshot=SpannedString(editor.text)
  val lossy=editor.text.getSpans(0,editor.length(),Any::class.java).any{it is WordBorder||it is WordUnderlineOff||it is Annotation}
  if(lossy){
   EpocDialogBuilder(context).titleUi("Niet alle opmaak wordt ondersteund").messageUi("Sommige opmaak kan in HTML veranderen of ontbreken.")
    .positiveUi("Exporteren"){_,_->chooseHtmlDestination(snapshot)}.negativeUi("Annuleren",null).showUi()
  }else chooseHtmlDestination(snapshot)
 }
 private fun chooseHtmlDestination(snapshot:SpannedString){
  val launched=OfficeFilePicker.create(host.activity,"text/html",title+".html"){uri->if(uri!=null)writeHtml(uri,snapshot)}
  if(!launched)host.error("Bestandskiezer openen is mislukt.")
 }
 private fun writeHtml(uri:android.net.Uri,snapshot:SpannedString){
  val progress="word-html-export-${java.util.UUID.randomUUID()}"
  EpocNotifications.progress(context,progress,Ui.text("HTML exporteren…"),app="Word")
  WORD_FILE_WORKER.execute{
   try{
    val html=WordHtml.encode(snapshot)
    val stream=host.activity.contentResolver.openOutputStream(uri,"wt")?:throw IllegalArgumentException("no output")
    stream.use{it.write(html.toByteArray(Charsets.UTF_8))}
    handler.post{EpocNotifications.completeProgress(context,progress,"Word")}
   }catch(_:Exception){handler.post{EpocNotifications.completeProgress(context,progress,"Word");host.error("HTML exporteren is mislukt; controleer het doelbestand.")}}
  }
 }
 private fun exportMarkdown(){
  val snapshot=SpannedString(editor.text);val progress="word-markdown-prepare-${java.util.UUID.randomUUID()}"
  EpocNotifications.progress(context,progress,Ui.text("Markdown exporteren…"),app="Word")
  WORD_FILE_WORKER.execute{try{
   val result=WordMarkdown.encode(snapshot)
   handler.post{EpocNotifications.completeProgress(context,progress,"Word");finishMarkdownExport(result)}
  }catch(_:Exception){handler.post{EpocNotifications.completeProgress(context,progress,"Word");host.error("Markdown exporteren is mislukt.")}}}
 }
 private fun finishMarkdownExport(result:WordMarkdown.Exported){
  if(result.unsupported){
   EpocDialogBuilder(context).titleUi("Niet alle opmaak wordt ondersteund").messageUi("Sommige opmaak kan in Markdown veranderen of ontbreken.")
    .positiveUi("Exporteren"){_,_->chooseMarkdownDestination(result.text)}.negativeUi("Annuleren",null).showUi()
  }else chooseMarkdownDestination(result.text)
 }
 private fun chooseMarkdownDestination(content:String){
  val launched=OfficeFilePicker.create(host.activity,"text/markdown",title+".md"){uri->if(uri!=null)writeMarkdown(uri,content)}
  if(!launched)host.error("Bestandskiezer openen is mislukt.")
 }
 private fun writeMarkdown(uri:android.net.Uri,content:String){
  val progress="word-markdown-export-${java.util.UUID.randomUUID()}"
  EpocNotifications.progress(context,progress,Ui.text("Markdown exporteren…"),app="Word")
  WORD_FILE_WORKER.execute{try{
   val stream=host.activity.contentResolver.openOutputStream(uri,"wt")?:throw IllegalArgumentException("no output")
   stream.use{it.write(content.toByteArray(Charsets.UTF_8))}
   handler.post{EpocNotifications.completeProgress(context,progress,"Word")}
  }catch(_:Exception){handler.post{EpocNotifications.completeProgress(context,progress,"Word");host.error("Markdown exporteren is mislukt.")}}}
 }
 private fun exportPdf(){
  val snapshot=SpannedString(editor.text)
  val launched=OfficeFilePicker.create(host.activity,"application/pdf",title+".pdf"){uri->if(uri!=null)writePdf(uri,snapshot)}
  if(!launched)host.error("Bestandskiezer openen is mislukt.")
 }
 private fun writePdf(uri:android.net.Uri,snapshot:SpannedString){
  val progress="word-pdf-export-${java.util.UUID.randomUUID()}"
  EpocNotifications.progress(context,progress,Ui.text("PDF exporteren…"),app="Word")
  WORD_FILE_WORKER.execute{try{
   val stream=host.activity.contentResolver.openOutputStream(uri,"wt")?:throw IllegalArgumentException("no output")
   stream.use{WordPdf.write(snapshot,it)}
   handler.post{EpocNotifications.completeProgress(context,progress,"Word")}
  }catch(_:Exception){handler.post{EpocNotifications.completeProgress(context,progress,"Word");host.error("PDF exporteren is mislukt; controleer het doelbestand.")}}}
 }
 private fun styleActive(bit:Int):Boolean {val(a,b)=range();return (if(a==b)maskAt(a)else editor.text.getSpans(a,b,StyleSpan::class.java).fold(0){v,span->v or span.style}) and bit!=0}
 private fun underlineActive():Boolean {val(a,b)=range();return editor.text.getSpans(a,b,WordUnderlineOff::class.java).isEmpty()&&editor.text.getSpans(a,b,UnderlineSpan::class.java).isNotEmpty()}
 private fun chooseParagraph()=choose("Alineastijl",arrayOf("Normaal","Kop 1","Kop 2")){paragraphStyle(it)}
 private fun chooseFont()=choose("Lettertype",arrayOf("Serif","Sans","Mono")){inline(TypefaceSpan::class.java){TypefaceSpan(arrayOf("serif","sans-serif","monospace")[it])}}
 private fun chooseSize()=choose("Lettergrootte",arrayOf("10 pt","12 pt","14 pt","16 pt","18 pt","22 pt","28 pt")){inline(AbsoluteSizeSpan::class.java){AbsoluteSizeSpan(intArrayOf(10,12,14,16,18,22,28)[it],true)}}
 private fun chooseAlignment()=choose("Uitlijning",arrayOf("Links","Midden","Rechts")){paragraph(AlignmentSpan.Standard::class.java){AlignmentSpan.Standard(arrayOf(Layout.Alignment.ALIGN_NORMAL,Layout.Alignment.ALIGN_CENTER,Layout.Alignment.ALIGN_OPPOSITE)[it])}}
 private fun chooseBorder()=choose("Alineakader",arrayOf("Geen kader","Kader")){paragraph(WordBorder::class.java){if(it==1)WordBorder()else null}}

 private val engine=Engine(context)
 private var id=doc?.optLong("id")?:Engine.nextId()
 private var title=doc?.optString("title")?:Ui.text("Nieuw document")
 private val body=JSONObject(doc?.optJSONObject("body")?.toString()?:"{}")
 private val editorIdentity=java.util.UUID.randomUUID().toString()
 private var savedBaseline=JSONObject().put("title",title).put("body",JSONObject(body.toString()))
 val editor=WordEditor(context)
 private val tools=mutableMapOf<String,TextView>()
 private val handler=Handler(Looper.getMainLooper())
 private val pending=Runnable{if(dirty)save()}
 private var restoring=true
 private var dirty=false
 /** False for a new document until the user types or saves: activating Word alone must not create an empty "Nieuw document". */
 private var stored=doc!=null
 private val paper get()=UiStyle.current().paper
 private val ink get()=UiStyle.current().ink
 private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()

 init{
  tag=DocumentSession(id);orientation=VERTICAL;setBackgroundColor(paper)
  val bar=LinearLayout(context)
  fun tool(key:String,label:String,width:Int){val t=NativeToolbar.selector(context,command("word.format.$key")){tools[key]?.text?:Ui.text(label)}.apply{textSize=15f;gravity=Gravity.CENTER;setPadding(dp(4),0,dp(4),0);isFocusable=false};tools[key]=t;bar.addView(t,LayoutParams(dp(width),dp(36),width.toFloat()))}
  tool("paragraph","Normaal ▾",148);tool("font","Serif ▾",148);tool("size","14 pt ▾",86)
  tool("bold","B",40);tools["bold"]!!.setTypeface(null,Typeface.BOLD)
  tool("italic","I",40);tools["italic"]!!.setTypeface(null,Typeface.ITALIC)
  tool("underline","U",40);tools["underline"]!!.paintFlags=tools["underline"]!!.paintFlags or Paint.UNDERLINE_TEXT_FLAG
  tool("align","≡ ▾",62);tool("border","▦ ▾",60);tool("bullets","• ≡",52)
  tools["paragraph"]!!.gravity=Gravity.START or Gravity.CENTER_VERTICAL;tools["font"]!!.gravity=Gravity.START or Gravity.CENTER_VERTICAL
  addView(HorizontalScrollView(context).apply{tag=TOP_TOOLBAR;isFillViewport=true;isHorizontalScrollBarEnabled=false;addView(bar)},LayoutParams(-1,dp(36)))
  editor.apply{
   gravity=Gravity.TOP or Gravity.START;setTextColor(ink);setBackgroundColor(paper);background=null
   typeface=Typeface.create("serif",Typeface.NORMAL);textSize=14f;includeFontPadding=false
   setPadding(dp(18),dp(4),dp(6),dp(4));setLineSpacing(0f,1.04f)
   inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
   setHorizontallyScrolling(false);setSelectAllOnFocus(false)
   setHighlightColor(UiStyle.current().selection);descriptionUi("Word tekst")
   setText(body.optString("text"));loadStyles()
   changed={if(!restoring)updateTools()}
   onFocusChangeListener=OnFocusChangeListener{_,focused->if(!focused&&dirty)save()}
   addTextChangedListener(object:TextWatcher{override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,a:Int){};override fun onTextChanged(s:CharSequence?,st:Int,b:Int,c:Int){};override fun afterTextChanged(s:Editable?){if(!restoring){dirty=true;handler.removeCallbacks(pending);handler.postDelayed(pending,300);updateTools()}}})
  }
  addView(ContentZoom(context,"Word",editor),LayoutParams(-1,0,1f));restoring=false;updateTools();Ui.watch(this,"word-locale"){updateTools()};UiStyle.watch(this,"word-theme"){setBackgroundColor(paper);editor.setTextColor(ink);editor.setHighlightColor(UiStyle.current().selection);editor.invalidate();NativeToolbar.refresh(bar)}
 }
 override fun onAttachedToWindow(){super.onAttachedToWindow();editor.post{editor.requestFocus()}}
 override fun onDetachedFromWindow(){handler.removeCallbacks(pending);save(explicit=true);super.onDetachedFromWindow()}
 private fun choose(title:String,labels:Array<String>,apply:(Int)->Unit){EpocDialogBuilder(context).titleUi(title).itemsUi(labels){_,n->apply(n);editor.requestFocus()}.negativeUi("Annuleren",null).showUi()}
 private fun range():Pair<Int,Int>{val a=editor.selectionStart.coerceAtLeast(0);val b=editor.selectionEnd.coerceAtLeast(0);return minOf(a,b) to maxOf(a,b)}
 private fun paragraphRange():Pair<Int,Int>{val(a,b)=range();val s=editor.text;val start=if(a==0)0 else s.lastIndexOf('\n',a-1)+1;val search=if(b>a&&s[b-1]=='\n')b-1 else b;val end=s.indexOf('\n',search).let{if(it<0)s.length else it+1};return start to end}
 private fun maskAt(position:Int):Int{val s=editor.text;val zero=s.getSpans(position,position,StyleSpan::class.java).lastOrNull{s.getSpanStart(it)==position&&s.getSpanEnd(it)==position};if(zero!=null)return zero.style;val p=if(position>0)position-1 else 0;return s.getSpans(p,minOf(p+1,s.length),StyleSpan::class.java).filter{s.getSpanStart(it)<=p&&s.getSpanEnd(it)>p}.fold(0){mask,span->mask or span.style}}
 private fun mark(){dirty=true;updateTools();editor.invalidate();save()}
 private fun copySpan(span:Any):Any?=when(span){is StyleSpan->StyleSpan(span.style);is UnderlineSpan->UnderlineSpan();is WordUnderlineOff->WordUnderlineOff();is TypefaceSpan->TypefaceSpan(span.family);is AbsoluteSizeSpan->AbsoluteSizeSpan(span.size,span.dip);is AlignmentSpan.Standard->AlignmentSpan.Standard(span.alignment);is BulletSpan->BulletSpan(dp(8),Color.BLACK);is WordBorder->WordBorder();is Annotation->Annotation(span.key,span.value);else->null}
 private fun removeRange(type:Class<*>,start:Int,end:Int){val s=editor.text;for(span in s.getSpans(start,end,type)){
  val left=s.getSpanStart(span);val right=s.getSpanEnd(span);if(start!=end&&(left>=end||right<=start))continue
  s.removeSpan(span)
  if(left<start)copySpan(span)?.let{s.setSpan(it,left,start,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)}
  if(right>end)copySpan(span)?.let{s.setSpan(it,end,right,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)}
 }}
 private fun inline(type:Class<*>,create:()->Any){val(start,end)=range();removeRange(type,start,end);editor.text.setSpan(create(),start,end,if(start==end)Spanned.SPAN_INCLUSIVE_INCLUSIVE else Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);mark()}
 fun toggleStyle(bit:Int){val(start,end)=range();val s=editor.text
  if(start==end){val mask=maskAt(start) xor bit;removeRange(StyleSpan::class.java,start,end);s.setSpan(StyleSpan(mask),start,end,Spanned.SPAN_INCLUSIVE_INCLUSIVE)}else{
   val spans=s.getSpans(start,end,StyleSpan::class.java);val points=(listOf(start,end)+spans.flatMap{listOf(s.getSpanStart(it).coerceIn(start,end),s.getSpanEnd(it).coerceIn(start,end))}).distinct().sorted()
   val segments=points.zipWithNext().map{(a,b)->Triple(a,b,spans.filter{s.getSpanStart(it)<=a&&s.getSpanEnd(it)>=b}.fold(0){m,v->m or v.style})}
   val enable=segments.any{it.third and bit==0};removeRange(StyleSpan::class.java,start,end)
   for((a,b,mask) in segments){val value=if(enable)mask or bit else mask and bit.inv();if(value!=0)s.setSpan(StyleSpan(value),a,b,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)}
  };mark();editor.requestFocus()
 }
 fun underline(){val(start,end)=range();val s=editor.text
  val disabled=s.getSpans(start,end,WordUnderlineOff::class.java).isNotEmpty()
  val spans=s.getSpans(start,end,UnderlineSpan::class.java)
  val enabled=!disabled&&(if(start==end)spans.isNotEmpty()else spans.any{s.getSpanStart(it)<=start&&s.getSpanEnd(it)>=end})
  removeRange(UnderlineSpan::class.java,start,end);removeRange(WordUnderlineOff::class.java,start,end)
  s.setSpan(if(enabled)WordUnderlineOff()else UnderlineSpan(),start,end,if(start==end)Spanned.SPAN_INCLUSIVE_INCLUSIVE else Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
  mark();editor.requestFocus()
 }
 private fun paragraph(type:Class<*>,create:()->Any?){val(start,end)=paragraphRange();removeRange(type,start,end);create()?.let{editor.text.setSpan(it,start,end,Spanned.SPAN_PARAGRAPH)};mark()}
 fun bullets(){val(a,b)=paragraphRange();val s=editor.text;val enabled=s.getSpans(a,b,BulletSpan::class.java).isNotEmpty();paragraph(BulletSpan::class.java){if(enabled)null else BulletSpan(dp(8),Color.BLACK)}}
 private fun paragraphStyle(style:Int){val(a,b)=paragraphRange();removeRange(Annotation::class.java,a,b);removeRange(AbsoluteSizeSpan::class.java,a,b);removeRange(StyleSpan::class.java,a,b);val size=intArrayOf(14,22,18)[style];editor.text.setSpan(AbsoluteSizeSpan(size,true),a,b,if(a==b)Spanned.SPAN_INCLUSIVE_INCLUSIVE else Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);if(style>0)editor.text.setSpan(StyleSpan(Typeface.BOLD),a,b,if(a==b)Spanned.SPAN_INCLUSIVE_INCLUSIVE else Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);editor.text.setSpan(Annotation("paragraphStyle",style.toString()),a,b,Spanned.SPAN_PARAGRAPH);mark()}
 private fun updateTools(){val(a,b)=range();val s=editor.text;val probe=if(a!=b)a else if(a>0)a-1 else 0
  val mask=if(a==b)maskAt(a)else s.getSpans(a,b,StyleSpan::class.java).fold(0){v,span->v or span.style}
  fun active(name:String,on:Boolean){tools[name]?.apply{isSelected=on}}
  active("bold",mask and Typeface.BOLD!=0);active("italic",mask and Typeface.ITALIC!=0);active("underline",s.getSpans(a,b,WordUnderlineOff::class.java).isEmpty()&&s.getSpans(a,b,UnderlineSpan::class.java).isNotEmpty())
  val pointFont=if(a==b)s.getSpans(a,a,TypefaceSpan::class.java).lastOrNull{s.getSpanStart(it)==a&&s.getSpanEnd(it)==a}else null
  val font=(pointFont?:s.getSpans(probe,minOf(s.length,probe+1),TypefaceSpan::class.java).lastOrNull())?.family?:"serif"
  val pointSize=if(a==b)s.getSpans(a,a,AbsoluteSizeSpan::class.java).lastOrNull{s.getSpanStart(it)==a&&s.getSpanEnd(it)==a}else null
  val size=(pointSize?:s.getSpans(probe,minOf(s.length,probe+1),AbsoluteSizeSpan::class.java).lastOrNull())?.size?:14
  tools["font"]?.text=(when(font){"sans-serif"->"Sans";"monospace"->"Mono";else->"Serif"})+" ▾";tools["size"]?.text="$size pt ▾"
  val(a0,b0)=paragraphRange();val heading=s.getSpans(a0,b0,Annotation::class.java).lastOrNull{it.key=="paragraphStyle"}?.value?.toIntOrNull()?:0
  tools["paragraph"]?.text=Ui.text(arrayOf("Normaal","Kop 1","Kop 2")[heading.coerceIn(0,2)])+" ▾";active("bullets",s.getSpans(a0,b0,BulletSpan::class.java).isNotEmpty());tools.values.forEach{NativeToolbar.refresh(it)}
 }
 fun find(){val field=EditText(context).apply{setSingleLine(true);descriptionUi("Zoektekst")};val dialog=EpocDialogBuilder(context).titleUi("Zoeken").setView(field).negativeUi("Annuleren",null).positiveUi("Volgende",null).createUi();dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{val query=field.text.toString();if(query.isNotEmpty()){val text=editor.text.toString();val from=editor.selectionEnd.coerceAtLeast(0);val found=text.indexOf(query,from,true).let{if(it<0)text.indexOf(query,0,true)else it};if(found>=0){dialog.dismiss();editor.requestFocus();editor.setSelection(found,found+query.length)}else field.errorUi("Niet gevonden")}}};dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);dialog.showUi()}
 fun save(explicit:Boolean=false,user:Boolean=false,done:((Boolean)->Unit)?=null){handler.removeCallbacks(pending);if(!WordPersistence.shouldSave(stored,dirty,user)){done?.invoke(false);return};stored=true;val s=editor.text;val styles=JSONArray()
  for(span in s.getSpans(0,s.length,Any::class.java)){val start=s.getSpanStart(span);val end=s.getSpanEnd(span);if(start<0||end<=start)continue
   val item=JSONObject().put("start",start).put("end",end)
   when(span){is StyleSpan->item.put("type","style").put("style",span.style);is UnderlineSpan->item.put("type","underline");is WordUnderlineOff->item.put("type","underlineOff");is TypefaceSpan->item.put("type","font").put("family",span.family);is AbsoluteSizeSpan->item.put("type","size").put("size",span.size);is AlignmentSpan.Standard->item.put("type","alignment").put("value",span.alignment.name);is BulletSpan->item.put("type","bullet");is WordBorder->item.put("type","border");is Annotation->if(span.key=="paragraphStyle")item.put("type","paragraphStyle").put("value",span.value)else continue;else->continue};styles.put(item)
  }
  body.put("text",s.toString()).put("styles",styles);val snapshot=JSONObject(body.toString());dirty=false
  engine.call(JSONObject().put("op","save").put("id",id).put("kind","word").put("title",title).put("baseline",JSONObject(savedBaseline.toString())).put("editor",editorIdentity).put("body",snapshot),{value->val result=value as JSONObject;id=result.getLong("id");title=result.getString("title");tag=DocumentSession(id);savedBaseline=JSONObject().put("title",title).put("body",JSONObject(snapshot.toString()));if(explicit)engine.call(JSONObject().put("op","office_flush").put("documentId",id));if(result.optBoolean("conflict"))EpocNotifications.show(context,Ui.text("Beide versies bewaard: conflict lokaal"),persistent=true,app="Word");done?.invoke(!result.optBoolean("conflict"))},{dirty=true;host.error(it);done?.invoke(false)})
 }
 private fun loadStyles(){val s=editor.text;val styles=body.optJSONArray("styles")?:return
  for(n in 0 until styles.length()){val v=styles.optJSONObject(n)?:continue;val a=v.optInt("start",-1);val b=v.optInt("end",-1);if(a<0||b<=a||b>s.length)continue
   val span:Any=when(v.optString("type","style")){"style"->StyleSpan(v.optInt("style"));"underline"->UnderlineSpan();"underlineOff"->WordUnderlineOff();"font"->TypefaceSpan(v.optString("family","serif"));"size"->AbsoluteSizeSpan(v.optInt("size",14).coerceIn(6,72),true);"alignment"->AlignmentSpan.Standard(try{Layout.Alignment.valueOf(v.optString("value"))}catch(e:Exception){Layout.Alignment.ALIGN_NORMAL});"bullet"->BulletSpan(dp(8),Color.BLACK);"border"->WordBorder();"paragraphStyle"->Annotation("paragraphStyle",v.optString("value","0"));else->continue}
   val paragraph=span is AlignmentSpan||span is BulletSpan||span is WordBorder||span is Annotation
   if(paragraph&&(a!=0&&s[a-1]!='\n'||b!=s.length&&s[b-1]!='\n'))continue
   s.setSpan(span,a,b,if(paragraph)Spanned.SPAN_PARAGRAPH else Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
  }
 }
}
private class WordEditor(context:android.content.Context):EditText(context){
 init{UiStyle.watch(this,"word-cursor"){invalidate()}}
 var changed:(()->Unit)?=null
 override fun onSelectionChanged(start:Int,end:Int){super.onSelectionChanged(start,end);changed?.invoke();invalidate()}
 override fun onDraw(c:Canvas){super.onDraw(c);if(!hasFocus()||selectionStart<0)return;val l=layout?:return;val start=text.lastIndexOf('\n',(selectionStart-1).coerceAtLeast(-1))+1;val line=l.getLineForOffset(start);val y=extendedPaddingTop+l.getLineTop(line)-scrollY+l.getLineAscent(line)*-.35f;val d=resources.displayMetrics.density;val path=Path().apply{moveTo(4*d,y-4*d);lineTo(9*d,y);lineTo(4*d,y+4*d);close()};c.drawPath(path,Paint(Paint.ANTI_ALIAS_FLAG).apply{color=UiStyle.current().ink})}
}
private class WordBorder:LineBackgroundSpan {
 override fun drawBackground(c:Canvas,p:Paint,left:Int,right:Int,top:Int,baseline:Int,bottom:Int,text:CharSequence,start:Int,end:Int,line:Int){val color=p.color;val style=p.style;val stroke=p.strokeWidth;p.color=0xff66735d.toInt();p.style=Paint.Style.STROKE;p.strokeWidth=1f;c.drawRect(left.toFloat(),top.toFloat(),right.toFloat(),bottom.toFloat(),p);p.color=color;p.style=style;p.strokeWidth=stroke}
}

private class WordUnderlineOff:CharacterStyle(),UpdateAppearance{override fun updateDrawState(p:TextPaint){p.isUnderlineText=false}}
