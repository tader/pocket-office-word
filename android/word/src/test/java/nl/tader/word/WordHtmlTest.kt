package nl.tader.word

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[27])
class WordHtmlTest {
 @Test fun htmlRoundTripRetainsTextAndBoldOffsets(){
  val input=SpannableString("Hallo wereld")
  input.setSpan(StyleSpan(Typeface.BOLD),0,5,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
  val result=WordHtml.decode(WordHtml.encode(input))
  assertEquals("Hallo wereld",result.body.getString("text"))
  val styles=result.body.getJSONArray("styles")
  assertTrue((0 until styles.length()).any{val s=styles.getJSONObject(it);s.optString("type")=="style"&&s.optInt("style") and Typeface.BOLD!=0&&s.optInt("start")==0&&s.optInt("end")==5})
 }
 @Test fun unsupportedHtmlIsReported(){
  val result=WordHtml.decode("<p>Hello <a href=\"https://example.test\">link</a></p><img src=\"x\">")
  assertTrue(result.unsupported)
  assertTrue(result.body.getString("text").contains("link"))
 }
 @Test fun importedStylesUseUtf16Offsets(){
  val result=WordHtml.decode("<p>A😀<b>tekst</b></p>")
  assertEquals("A😀tekst",result.body.getString("text"))
  val styles=result.body.getJSONArray("styles")
  assertTrue((0 until styles.length()).any{val s=styles.getJSONObject(it);s.optString("type")=="style"&&s.optInt("start")==3&&s.optInt("end")==8})
 }
}
