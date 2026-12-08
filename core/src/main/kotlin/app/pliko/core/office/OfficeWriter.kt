package app.pliko.core.office

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
private const val REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val R_DOC = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

internal fun xmlEscape(s: String): String {
    val sb = StringBuilder(s.length + 16)
    for (c in s) when {
        c == '&' -> sb.append("&amp;")
        c == '<' -> sb.append("&lt;")
        c == '>' -> sb.append("&gt;")
        c == '"' -> sb.append("&quot;")
        // XML 1.0 forbids most control characters.
        c < ' ' && c != '\t' && c != '\n' && c != '\r' -> {}
        c == '￾' || c == '￿' -> {}
        else -> sb.append(c)
    }
    return sb.toString()
}

private fun ZipOutputStream.put(name: String, text: String) = put(name, text.toByteArray(Charsets.UTF_8))
private fun ZipOutputStream.put(name: String, bytes: ByteArray) {
    putNextEntry(ZipEntry(name))
    write(bytes)
    closeEntry()
}

/** A picture to place in a document: JPEG or PNG bytes and its size in pixels. */
class OfficeImage(val bytes: ByteArray, val widthPx: Int, val heightPx: Int) {
    val extension: String get() = if (bytes.size > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) "png" else "jpeg"
}

/** One PDF page for [DocxWriter]: its text paragraphs, or a picture when it has no text. */
class DocxPage(val paragraphs: List<String>, val image: OfficeImage? = null)

/** Writes a plain Word document (paragraphs, pictures, a page break after every page). */
object DocxWriter {
    /** A4 with 2.5 cm margins: the text width in EMU. */
    private const val TEXT_WIDTH_EMU = 5760720L
    private const val TEXT_HEIGHT_EMU = 8892540L

    fun write(out: OutputStream, pages: List<DocxPage>) {
        val zip = ZipOutputStream(out)
        val body = StringBuilder()
        val rels = StringBuilder()
        var imageNo = 0
        pages.forEachIndexed { i, page ->
            for (text in page.paragraphs) {
                body.append("<w:p>")
                val lines = text.split('\n')
                body.append("<w:r>")
                lines.forEachIndexed { li, line ->
                    if (li > 0) body.append("<w:br/>")
                    body.append("<w:t xml:space=\"preserve\">").append(xmlEscape(line)).append("</w:t>")
                }
                body.append("</w:r></w:p>")
            }
            page.image?.let { img ->
                imageNo++
                val rid = "rIdImg$imageNo"
                val name = "image$imageNo.${img.extension}"
                zip.put("word/media/$name", img.bytes)
                rels.append("<Relationship Id=\"$rid\" Type=\"$R_DOC/image\" Target=\"media/$name\"/>")
                var cx = TEXT_WIDTH_EMU
                var cy = if (img.widthPx > 0) cx * img.heightPx / img.widthPx else cx
                if (cy > TEXT_HEIGHT_EMU) { cx = cx * TEXT_HEIGHT_EMU / cy; cy = TEXT_HEIGHT_EMU }
                body.append(
                    "<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">" +
                        "<wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$imageNo\" name=\"Picture $imageNo\"/>" +
                        "<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>" +
                        "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">" +
                        "<pic:pic><pic:nvPicPr><pic:cNvPr id=\"$imageNo\" name=\"$name\"/><pic:cNvPicPr/></pic:nvPicPr>" +
                        "<pic:blipFill><a:blip r:embed=\"$rid\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
                        "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
                        "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>" +
                        "</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>",
                )
            }
            if (i < pages.size - 1) body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
        }
        if (pages.isEmpty()) body.append("<w:p/>")

        zip.put(
            "[Content_Types].xml",
            XML_HEAD + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Default Extension=\"png\" ContentType=\"image/png\"/>" +
                "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" +
                "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
                "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
                "</Types>",
        )
        zip.put(
            "_rels/.rels",
            XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                "<Relationship Id=\"rId1\" Type=\"$R_DOC/officeDocument\" Target=\"word/document.xml\"/></Relationships>",
        )
        zip.put(
            "word/_rels/document.xml.rels",
            XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                "<Relationship Id=\"rIdStyles\" Type=\"$R_DOC/styles\" Target=\"styles.xml\"/>" + rels + "</Relationships>",
        )
        zip.put(
            "word/styles.xml",
            XML_HEAD + "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
                "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"Calibri\" w:cs=\"Calibri\"/>" +
                "<w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/></w:rPr></w:rPrDefault>" +
                "<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"264\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>" +
                "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>" +
                "</w:styles>",
        )
        zip.put(
            "word/document.xml",
            XML_HEAD + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
                "xmlns:r=\"$R_DOC\" " +
                "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" " +
                "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
                "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><w:body>" + body +
                "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
                "<w:pgMar w:top=\"1417\" w:right=\"1417\" w:bottom=\"1417\" w:left=\"1417\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr>" +
                "</w:body></w:document>",
        )
        zip.finish()
    }
}

/** Writes a PowerPoint file with one full-slide picture per slide (PDF pages). */
object PptxWriter {
    private fun res(name: String): String =
        PptxWriter::class.java.getResourceAsStream("/office/pptx/$name")?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("missing resource $name")

    /** [slideWidthEmu] × [slideHeightEmu] slides, each filled by one of [images]. */
    fun write(out: OutputStream, slideWidthEmu: Long, slideHeightEmu: Long, images: Sequence<OfficeImage>) {
        val zip = ZipOutputStream(out)
        val slideIds = StringBuilder()
        val presRels = StringBuilder()
        val overrides = StringBuilder()
        var n = 0
        for (img in images) {
            n++
            val name = "image$n.${img.extension}"
            zip.put("ppt/media/$name", img.bytes)
            // Fit the picture into the slide, centred.
            var w = slideWidthEmu
            var h = if (img.widthPx > 0) w * img.heightPx / img.widthPx else slideHeightEmu
            if (h > slideHeightEmu) { w = w * slideHeightEmu / h; h = slideHeightEmu }
            val x = (slideWidthEmu - w) / 2
            val y = (slideHeightEmu - h) / 2
            zip.put(
                "ppt/slides/slide$n.xml",
                XML_HEAD + "<p:sld xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"$R_DOC\" " +
                    "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"><p:cSld><p:spTree>" +
                    "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
                    "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>" +
                    "<p:pic><p:nvPicPr><p:cNvPr id=\"2\" name=\"Page $n\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>" +
                    "<p:blipFill><a:blip r:embed=\"rId2\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>" +
                    "<p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$w\" cy=\"$h\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>" +
                    "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>",
            )
            zip.put(
                "ppt/slides/_rels/slide$n.xml.rels",
                XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                    "<Relationship Id=\"rId1\" Type=\"$R_DOC/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>" +
                    "<Relationship Id=\"rId2\" Type=\"$R_DOC/image\" Target=\"../media/$name\"/></Relationships>",
            )
            slideIds.append("<p:sldId id=\"${255 + n}\" r:id=\"rIdS$n\"/>")
            presRels.append("<Relationship Id=\"rIdS$n\" Type=\"$R_DOC/slide\" Target=\"slides/slide$n.xml\"/>")
            overrides.append("<Override PartName=\"/ppt/slides/slide$n.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>")
        }
        zip.put("ppt/slideMasters/slideMaster1.xml", res("slideMaster1.xml"))
        zip.put("ppt/slideMasters/_rels/slideMaster1.xml.rels", res("slideMaster1.xml.rels"))
        zip.put("ppt/slideLayouts/slideLayout1.xml", res("slideLayout1.xml"))
        zip.put("ppt/slideLayouts/_rels/slideLayout1.xml.rels", res("slideLayout1.xml.rels"))
        zip.put("ppt/theme/theme1.xml", res("theme1.xml"))
        zip.put("ppt/presProps.xml", res("presProps.xml"))
        zip.put("ppt/viewProps.xml", res("viewProps.xml"))
        zip.put("ppt/tableStyles.xml", res("tableStyles.xml"))
        zip.put(
            "ppt/presentation.xml",
            XML_HEAD + "<p:presentation xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"$R_DOC\" " +
                "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" saveSubsetFonts=\"1\">" +
                "<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rIdM\"/></p:sldMasterIdLst>" +
                (if (n > 0) "<p:sldIdLst>$slideIds</p:sldIdLst>" else "") +
                "<p:sldSz cx=\"$slideWidthEmu\" cy=\"$slideHeightEmu\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/>" +
                res("defaultTextStyle.xml") + "</p:presentation>",
        )
        zip.put(
            "ppt/_rels/presentation.xml.rels",
            XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                "<Relationship Id=\"rIdM\" Type=\"$R_DOC/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>" +
                "<Relationship Id=\"rIdT\" Type=\"$R_DOC/theme\" Target=\"theme/theme1.xml\"/>" +
                "<Relationship Id=\"rIdP\" Type=\"$R_DOC/presProps\" Target=\"presProps.xml\"/>" +
                "<Relationship Id=\"rIdV\" Type=\"$R_DOC/viewProps\" Target=\"viewProps.xml\"/>" +
                "<Relationship Id=\"rIdTS\" Type=\"$R_DOC/tableStyles\" Target=\"tableStyles.xml\"/>" +
                presRels + "</Relationships>",
        )
        zip.put(
            "_rels/.rels",
            XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                "<Relationship Id=\"rId1\" Type=\"$R_DOC/officeDocument\" Target=\"ppt/presentation.xml\"/></Relationships>",
        )
        val pml = "application/vnd.openxmlformats-officedocument.presentationml"
        zip.put(
            "[Content_Types].xml",
            XML_HEAD + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Default Extension=\"png\" ContentType=\"image/png\"/>" +
                "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" +
                "<Override PartName=\"/ppt/presentation.xml\" ContentType=\"$pml.presentation.main+xml\"/>" +
                "<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"$pml.slideMaster+xml\"/>" +
                "<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"$pml.slideLayout+xml\"/>" +
                "<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>" +
                "<Override PartName=\"/ppt/presProps.xml\" ContentType=\"$pml.presProps+xml\"/>" +
                "<Override PartName=\"/ppt/viewProps.xml\" ContentType=\"$pml.viewProps+xml\"/>" +
                "<Override PartName=\"/ppt/tableStyles.xml\" ContentType=\"$pml.tableStyles+xml\"/>" +
                overrides + "</Types>",
        )
        zip.finish()
    }
}
