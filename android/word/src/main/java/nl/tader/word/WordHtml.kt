package nl.tader.word

import android.graphics.Typeface
import android.text.Html
import android.text.Spanned
import android.text.style.*
import org.json.JSONArray
import org.json.JSONObject

/** HTML conversion uses Word's persisted UTF-16 offsets, never HTML byte offsets. */
internal object WordHtml {
 data class Imported(val body:JSONObject,val unsupported:Boolean)
 private val supportedTags=setOf("html","head","body","p","div","br","b","strong","i","em","u","ul","li","h1","h2")

 fun decode(html:String):Imported {
  val text=Html.fromHtml(html,Html.FROM_HTML_MODE_COMPACT)
  val value=text.toString().trimEnd('\n')
  var unsupported=Regex("<\\s*/?\\s*([a-zA-Z][a-zA-Z0-9]*)\\b[^>]*>").findAll(html).any{it.groupValues[1].lowercase() !in supportedTags}
  // Attribute handling differs across Android versions; report potential loss.
  if(Regex("<\\s*[a-zA-Z][a-zA-Z0-9]*\\s+[^>]+>").containsMatchIn(html))unsupported=true
  val styles=JSONArray()
  for(span in text.getSpans(0,text.length,Any::class.java)){
   val a=text.getSpanStart(span);val b=text.getSpanEnd(span).coerceAtMost(value.length)
   if(a<0||a>=b)continue
   val item=JSONObject().put("start",a).put("end",b)
   when(span){
    is StyleSpan->item.put("type","style").put("style",span.style and (Typeface.BOLD or Typeface.ITALIC))
    is UnderlineSpan->item.put("type","underline")
    is TypefaceSpan->item.put("type","font").put("family",span.family?:"serif")
    is AbsoluteSizeSpan->item.put("type","size").put("size",span.size.coerceIn(6,72))
    is AlignmentSpan->item.put("type","alignment").put("value",span.alignment.name)
    is BulletSpan->item.put("type","bullet")
    is RelativeSizeSpan->{
     val factor=span.sizeChange
     val paragraph=(a==0||value[a-1]=='\n')&&(b==value.length||value[b-1]=='\n'||value[b]=='\n')
     if(paragraph&&factor>=1.4f){
      val heading=if(factor>=1.45f)1 else 2
      val paragraphEnd=if(b<value.length&&value[b]=='\n')b+1 else b
      styles.put(JSONObject().put("type","paragraphStyle").put("value",heading.toString()).put("start",a).put("end",paragraphEnd))
      item.put("type","size").put("size",if(heading==1)22 else 18)
     }else{unsupported=true;item.put("type","size").put("size",(14*factor).toInt().coerceIn(6,72))}
    }
    else->{if(span is CharacterStyle||span is ParagraphStyle)unsupported=true;continue}
   }
   if((span is AlignmentSpan||span is BulletSpan)&&(a!=0&&value[a-1]!='\n'||b!=value.length&&value[b-1]!='\n')){unsupported=true;continue}
   styles.put(item)
  }
  return Imported(JSONObject().put("text",value).put("styles",styles),unsupported)
 }

 fun encode(text:Spanned):String = "<!doctype html><html><head><meta charset=\"utf-8\"></head><body>"+
  Html.toHtml(text,Html.TO_HTML_PARAGRAPH_LINES_INDIVIDUAL)+"</body></html>"
}
