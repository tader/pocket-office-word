package nl.tader.word

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import java.io.OutputStream

/** Paginated A4 export; layout and file writing are performed off the UI thread. */
object WordPdf {
 fun write(text:Spanned,output:OutputStream){
  val pageWidth=595;val pageHeight=842;val margin=36;val width=pageWidth-2*margin;val height=pageHeight-2*margin
  val paint=TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=14f;typeface=Typeface.SERIF;density=1f}
  val layout=StaticLayout.Builder.obtain(text,0,text.length,paint,width).setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
  val document=PdfDocument()
  try{
   var line=0;var number=1
   do{
    val top=layout.getLineTop(line);var end=line
    while(end<layout.lineCount&&layout.getLineBottom(end)-top<=height)end++
    if(end==line)end++
    val page=document.startPage(PdfDocument.PageInfo.Builder(pageWidth,pageHeight,number++).create())
    val canvas=page.canvas;canvas.save();canvas.clipRect(margin,margin,pageWidth-margin,pageHeight-margin);canvas.translate(margin.toFloat(),(margin-top).toFloat());layout.draw(canvas);canvas.restore()
    document.finishPage(page);line=end
   }while(line<layout.lineCount)
   document.writeTo(output)
  }finally{document.close()}
 }
}
