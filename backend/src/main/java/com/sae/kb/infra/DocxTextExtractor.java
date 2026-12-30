package com.sae.kb.infra;

import com.sae.kb.domain.KbParseException;
import com.sae.kb.domain.ParsedDocument;
import com.sae.kb.domain.ParsedPage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.springframework.stereotype.Component;

/**
 * DOCX 文本抽取（POI XWPF）：按正文段落顺序取文本，每段一行；DOCX 无固定分页，页数记 1（全文作为第 1 页文本）。
 *
 * <p>失败口径：不是有效 DOCX / 文件损坏 → {@link KbParseException#CORRUPT}。</p>
 */
@Component
public class DocxTextExtractor {

    /** 抽取 DOCX 全文（单页）。 */
    public ParsedDocument extract(byte[] bytes) {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder sb = new StringBuilder();
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                String text = paragraph.getText();
                if (text == null || text.isBlank()) {
                    continue;
                }
                sb.append(text.replace("\r\n", "\n").replace('\r', '\n')).append('\n');
            }
            String fullText = sb.toString();
            List<ParsedPage> pages = List.of(new ParsedPage(1, fullText, 0));
            return new ParsedDocument(1, fullText, pages);
        } catch (IOException | RuntimeException ex) {
            throw new KbParseException(KbParseException.CORRUPT);
        }
    }
}
