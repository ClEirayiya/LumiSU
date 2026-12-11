package me.weishu.claudsu.screenshot

import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The about page's strings, read as data.
 *
 * Two things here cannot be seen in a render:
 *
 *  * that the group row opens the *exact* URL the user dictated — a render shows a label, not a
 *    destination, and paparazzi cannot tap;
 *  * that the retired developer links are gone everywhere, not just in the locale that happened
 *    to be rendered.
 *
 * The URL carries `%2B`, `%2F` and `&`. The `&` has to be `&amp;` in the XML or aapt fails, and
 * `%2B` has to survive untouched — that is why the resource needs `formatted="false"`: without
 * it aapt reads `%2B` as a format specifier and rejects the file. Parsing the XML here (rather
 * than grepping) checks the value aapt will actually compile.
 */
class AboutResourcesTest {

    private val groupUrl =
        "https://qun.qq.com/universal-share/share?ac=1&authKey=CdUHmaAoDMHvj9d5f48ModHAzs1%2B3RdA7whYoe0pDlTWHEDeOTOyi3Aegll6F4nt&busi_data=eyJncm91cENvZGUiOiIxMTM0NzY3ODIyIiwidG9rZW4iOiJXQm5QdUNoQWt0RERsS1FOaGJIK2NiczAvTGZFYVV4MVl1TEJBR2krdXF1ZmhnTXVoRGVzUy81dTNmaXUwRDM2IiwidWluIjoiMzQ4ODY2ODEyMSJ9&data=VkGj9JmicPcfZBKJYp3ZrQy34U9OAEce5SFnMmje4ATc2Epmokt9XWjapnkopIwh9kq-eO2ArG5uCdljZfchPw&svctype=4&tempid=h5_group_info"

    private data class Locale(val dir: String, val groupLabel: String, val developer: String)

    private val locales = listOf(
        Locale("values", "LumiSU Official Group", "Developer"),
        Locale("values-zh-rCN", "LumiSU 官方交流群", "开发者"),
        Locale("values-zh-rHK", "LumiSU 官方交流群", "開發者"),
    )

    @Test
    fun theGroupRowCarriesTheExactShareLink() {
        for (locale in locales) {
            val url = string(locale, "about_group_url")
            check(url == groupUrl) {
                "${locale.dir}: about_group_url is\n  $url\nbut the dictated link is\n  $groupUrl"
            }
        }
    }

    @Test
    fun theGroupLabelAndDeveloperNamesAreTheAgreedWords() {
        for (locale in locales) {
            check(string(locale, "about_group") == locale.groupLabel) {
                "${locale.dir}: about_group is \"${string(locale, "about_group")}\", " +
                    "expected \"${locale.groupLabel}\""
            }
            check(string(locale, "about_developer_one_name") == locale.developer) {
                "${locale.dir}: about_developer_one_name is " +
                    "\"${string(locale, "about_developer_one_name")}\", expected \"${locale.developer}\""
            }
            check(string(locale, "about_developer_two_name") == locale.developer) {
                "${locale.dir}: about_developer_two_name is " +
                    "\"${string(locale, "about_developer_two_name")}\", expected \"${locale.developer}\""
            }
        }
    }

    @Test
    fun theRetiredDeveloperLinksAreGoneEverywhere() {
        val retired = listOf(
            "about_developer_join",
            "about_developer_one_url",
            "about_developer_two_url",
        )
        for (locale in locales) {
            val names = elements(locale).mapNotNull { it.getAttribute("name").ifBlank { null } }.toSet()
            for (key in retired) {
                check(key !in names) { "${locale.dir}: $key is still in strings.xml" }
            }
        }
    }

    @Test
    fun theGroupUrlIsMarkedUntranslatableAndUnformatted() {
        for (locale in locales) {
            val element = elements(locale).firstOrNull { it.getAttribute("name") == "about_group_url" }
            checkNotNull(element) { "${locale.dir}: about_group_url is missing" }
            check(element.getAttribute("translatable") == "false") {
                "${locale.dir}: about_group_url must be translatable=\"false\""
            }
            check(element.getAttribute("formatted") == "false") {
                "${locale.dir}: about_group_url must be formatted=\"false\" or aapt reads %2B as a format specifier"
            }
        }
    }

    @Test
    fun theQqChannelLinkInSourceCodeIsLeftAlone() {
        val zh = string(locales.first { it.dir == "values-zh-rCN" }, "about_source_code")
        check("https://pd.qq.com/s/8lipl1brp" in zh) {
            "values-zh-rCN: about_source_code no longer points at the QQ channel: $zh"
        }
    }

    private fun string(locale: Locale, key: String): String {
        val element = elements(locale).firstOrNull { it.getAttribute("name") == key }
        checkNotNull(element) { "${locale.dir}: $key is missing" }
        return element.textContent.trim()
    }

    /** The `<string>` elements of one locale, with entities already resolved by the parser. */
    private fun elements(locale: Locale): List<Element> {
        val file = resolveResources().resolve(locale.dir).resolve("strings.xml")
        check(file.isFile) { "missing ${file.absolutePath}" }
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun resolveResources(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "src/main/res")
            if (candidate.isDirectory) return candidate
            val nested = File(dir, "app/src/main/res")
            if (nested.isDirectory) return nested
            dir = dir.parentFile
        }
        error("could not find src/main/res from ${File("").absolutePath}")
    }
}
