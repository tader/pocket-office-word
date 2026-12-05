package nl.tader.word

import android.graphics.Typeface
import android.text.Annotation
import android.text.Spanned
import android.text.style.*
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer

/** CommonMark parser plus a deliberately conservative exporter of Word's supported spans. */
internal object WordMarkdown {
 data class Exported(val text:String,val unsupported:Boolean)
 private val parser=Parser.builder().build()
 private val html=HtmlRenderer.builder().sanitizeUrls(true).build()

 fun decode(markdown:String):WordHtml.Imported=WordHtml.decode(html.render(parser.parse(markdown)))

 fun encode(document:Spanned):Exported {
  val all=document.getSpans(0,document.length,Any::class.java)
  var unsupported=all.any{it is AlignmentSpan||it is TypefaceSpan||it.javaClass.simpleName in setOf("WordBorder","WordUnderlineOff")}
  val output=StringBuilder();var start=0;var previousBullet=false
  while(start<document.length){
   val newline=document.indexOf('\n',start).let{if(it<0)document.length else it}
   val end=if(newline<document.length)newline+1 else newline
   val paragraphSpans=document.getSpans(start,end,Annotation::class.java)
   val heading=paragraphSpans.lastOrNull{it.key=="paragraphStyle"}?.value?.toIntOrNull()?.coerceIn(0,2)?:0
   val bullet=document.getSpans(start,end,BulletSpan::class.java).isNotEmpty()
   val sizes=document.getSpans(start,end,AbsoluteSizeSpan::class.java)
   if(sizes.any{size->heading==0||document.getSpanStart(size)>start||document.getSpanEnd(size)<newline})unsupported=true
   if(output.isNotEmpty()&&!(bullet&&previousBullet))output.append('\n')
   if(heading>0)output.append("#".repeat(heading)).append(' ') else if(bullet)output.append("- ")
   if(start==newline){output.append("<br>");unsupported=true}
   var pos=start
   while(pos<newline){
    val next=document.nextSpanTransition(pos,newline,CharacterStyle::class.java).coerceAtMost(newline)
    val active=document.getSpans(pos,next,StyleSpan::class.java).fold(0){mask,s->mask or s.style}
    val underline=document.getSpans(pos,next,UnderlineSpan::class.java).isNotEmpty()
    if(active and Typeface.BOLD!=0)output.append("<strong>")
    if(active and Typeface.ITALIC!=0)output.append("<em>")
    if(underline)output.append("<u>")
    for(c in document.subSequence(pos,next)){
     if(c.code in 33..126&&!c.isLetterOrDigit())output.append('\\')
     output.append(c)
    }
    if(underline)output.append("</u>")
    if(active and Typeface.ITALIC!=0)output.append("</em>")
    if(active and Typeface.BOLD!=0)output.append("</strong>")
    pos=next
   }
   output.append('\n');previousBullet=bullet;start=end
  }
  if(document.endsWith('\n')){output.append("\n<br>\n");unsupported=true}
  return Exported(output.toString(),unsupported)
 }
}
