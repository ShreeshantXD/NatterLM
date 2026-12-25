package dev.natter.mobile

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class DocxAttachmentTest {
    private fun docx(documentXml: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(documentXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return bytes.toByteArray()
    }

    @Test
    fun extractsParagraphsTabsAndEntities() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Hello</w:t></w:r><w:r><w:t xml:space="preserve"> world</w:t></w:r></w:p>
                <w:p><w:r><w:t>Tom &amp; Jerry</w:t><w:tab/><w:t>2026</w:t></w:r></w:p>
              </w:body>
            </w:document>
        """.trimIndent()
        val text = extractDocxText(ByteArrayInputStream(docx(xml)))
        assertEquals("Hello world\nTom & Jerry\t2026", text)
    }

    @Test(expected = java.io.IOException::class)
    fun rejectsZipWithoutDocumentXml() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("other.xml"))
            zip.write("<x/>".toByteArray())
            zip.closeEntry()
        }
        extractDocxText(ByteArrayInputStream(bytes.toByteArray()))
    }
}
