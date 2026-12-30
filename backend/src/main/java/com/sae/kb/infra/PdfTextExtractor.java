package com.sae.kb.infra;

import com.sae.kb.domain.KbParseException;
import com.sae.kb.domain.ParsedDocument;
import com.sae.kb.domain.ParsedPage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

/**
 * PDF 文本抽取（PDFBox 3）：逐页抽取并按页保留区间（切片/锚点都依赖页内偏移）。
 *
 * <p>失败口径：加密 → {@link KbParseException#ENCRYPTED}；读取/解析异常（损坏、不是 PDF）→
 * {@link KbParseException#CORRUPT}。无文本/无条款由 app 层进一步判定。</p>
 *
 * <p>每页文本规范化：\r\n、\r 统一为 \n；非空页保证以 \n 结尾，这样各页首尾相接得到的全文不会把
 * 上一页最后一行与下一页第一行粘成一行（条款起始行识别依赖行边界）。</p>
 */
@Component
public class PdfTextExtractor {

    /** 抽取 PDF 全文（按页）。 */
    public ParsedDocument extract(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()) {
                throw new KbParseException(KbParseException.ENCRYPTED);
            }
            int pageCount = document.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            List<ParsedPage> pages = new ArrayList<>();
            StringBuilder fullText = new StringBuilder();
            for (int pageNo = 1; pageNo <= pageCount; pageNo++) {
                stripper.setStartPage(pageNo);
                stripper.setEndPage(pageNo);
                String pageText = normalizePageText(stripper.getText(document));
                pages.add(new ParsedPage(pageNo, pageText, fullText.length()));
                fullText.append(pageText);
            }
            return new ParsedDocument(pageCount, fullText.toString(), pages);
        } catch (InvalidPasswordException ex) {
            throw new KbParseException(KbParseException.ENCRYPTED);
        } catch (KbParseException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new KbParseException(KbParseException.CORRUPT);
        }
    }

    private static String normalizePageText(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        if (!text.isEmpty() && !text.endsWith("\n")) {
            text = text + "\n";
        }
        return text;
    }
}
