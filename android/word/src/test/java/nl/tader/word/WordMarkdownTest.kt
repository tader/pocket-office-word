package nl.tader.word

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.Annotation
import android.text.style.BulletSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[27])
class WordMarkdownTest {
 @Test fun commonmarkImportsNestedEmphasisAndWarnsForLinks(){
  val result=WordMarkdown.decode("**Vet en *cursief*** [link](https://example.test)")
  assertEquals("Vet en cursief link",result.body.getString("text"))
  val styles=result.body.getJSONArray("styles")
  assertTrue((0 until styles.length()).any{styles.getJSONObject(it).optInt("style") and Typeface.BOLD!=0})
  assertTrue((0 until styles.length()).any{styles.getJSONObject(it).optInt("style") and Typeface.ITALIC!=0})
  assertTrue(result.unsupported)
 }
 @Test fun exportedMarkdownRoundTripsFormattingAndPunctuation(){
  val text=SpannableString("Vet & _speciaal_")
  text.setSpan(StyleSpan(Typeface.BOLD),0,3,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
  val exported=WordMarkdown.encode(text)
  assertFalse(exported.unsupported)
  val imported=WordMarkdown.decode(exported.text)
  assertEquals(text.toString(),imported.body.getString("text"))
  val styles=imported.body.getJSONArray("styles")
  assertTrue((0 until styles.length()).any{val s=styles.getJSONObject(it);s.optInt("style") and Typeface.BOLD!=0&&s.optInt("start")==0&&s.optInt("end")==3})
 }
 @Test fun exportReportsUnrepresentableFont(){
  val text=SpannableString("voorbeeld")
  text.setSpan(TypefaceSpan("monospace"),0,text.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
  assertTrue(WordMarkdown.encode(text).unsupported)
 }
 @Test fun commonmarkHeadingAndBulletsSurviveImport(){
  val result=WordMarkdown.decode("# Kop\n\n- Eerste\n- Tweede")
  assertEquals("Kop\nEerste\nTweede",result.body.getString("text"))
  val styles=result.body.getJSONArray("styles")
  assertTrue(styles.toString(),(0 until styles.length()).any{val s=styles.getJSONObject(it);s.optString("type")=="paragraphStyle"&&s.optString("value")=="1"})
  assertTrue((0 until styles.length()).any{styles.getJSONObject(it).optString("type")=="bullet"})
 }
 @Test fun exportsHeadingAndBulletAsMarkdown(){
  val text=SpannableString("Kop\nPunt")
  text.setSpan(Annotation("paragraphStyle","1"),0,4,Spanned.SPAN_PARAGRAPH)
  text.setSpan(BulletSpan(),4,text.length,Spanned.SPAN_PARAGRAPH)
  val markdown=WordMarkdown.encode(text).text
  assertTrue(markdown.startsWith("# Kop"));assertTrue(markdown.contains("- Punt"))
  val restored=WordMarkdown.decode(markdown)
  assertEquals("Kop\nPunt",restored.body.getString("text"))
 }
}
