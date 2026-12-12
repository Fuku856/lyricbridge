package com.lyricbridge.app;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * XML の歌詞（TTML、プチリリの wsy）を行単位の LRC にする。
 * 単語ごとの時刻は使わず、行の開始時刻だけを取る（ColorOS の歌詞レイヤーは行単位）。
 */
public final class XmlLyrics {

    private XmlLyrics() {
    }

    /** DOCTYPE / 外部エンティティを含むものは読まない。壊れていれば null。 */
    static Document parse(String xml) {
        if (xml == null) {
            return null;
        }
        String head = xml.length() > 4096 ? xml.substring(0, 4096) : xml;
        if (head.contains("<!DOCTYPE") || head.contains("<!ENTITY") || xml.contains("<!ENTITY")) {
            return null;
        }
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            trySet(f, "http://apache.org/xml/features/disallow-doctype-decl", true);
            trySet(f, "http://xml.org/sax/features/external-general-entities", false);
            trySet(f, "http://xml.org/sax/features/external-parameter-entities", false);
            f.setNamespaceAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            b.setErrorHandler(null);
            return b.parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            return null;
        }
    }

    private static void trySet(DocumentBuilderFactory f, String feature, boolean on) {
        try {
            f.setFeature(feature, on);
        } catch (Exception ignored) {
            // Android の実装は一部の feature を知らない。外部エンティティはそもそも取りに行かない
        }
    }

    /** 名前空間の接頭辞を無視して、名前が一致する要素を文書順に集める。 */
    static List<Element> elements(Node root, String localName) {
        List<Element> out = new ArrayList<>();
        if (root == null) {
            return out;
        }
        collect(root, localName, out);
        return out;
    }

    private static void collect(Node n, String localName, List<Element> out) {
        NodeList kids = n.getChildNodes();
        for (int k = 0; k < kids.getLength(); k++) {
            Node c = kids.item(k);
            if (c.getNodeType() == Node.ELEMENT_NODE) {
                if (localName.equalsIgnoreCase(local(c.getNodeName()))) {
                    out.add((Element) c);
                }
                collect(c, localName, out);
            }
        }
    }

    private static String local(String name) {
        int colon = name.indexOf(':');
        return colon < 0 ? name : name.substring(colon + 1);
    }

    /** 直下（子孫ではなく子）の要素のテキスト。無ければ null。 */
    static String childText(Element e, String localName) {
        NodeList kids = e.getChildNodes();
        for (int k = 0; k < kids.getLength(); k++) {
            Node c = kids.item(k);
            if (c.getNodeType() == Node.ELEMENT_NODE && localName.equalsIgnoreCase(local(c.getNodeName()))) {
                return c.getTextContent();
            }
        }
        return null;
    }

    // ---- プチリリ wsy ----

    /**
     * {@code <wsy><line><linestring>行</linestring><word><starttime>ms</starttime>…</word>…</line>…</wsy>}
     * 行の時刻は、その行の単語の starttime（ミリ秒）のうち最も早いもの。
     */
    public static String wsyToLrc(String xml) {
        Document d = parse(xml);
        if (d == null) {
            return null;
        }
        List<Lrc.Line> lines = new ArrayList<>();
        for (Element line : elements(d, "line")) {
            String text = childText(line, "linestring");
            text = text == null ? "" : text.replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) {
                continue;
            }
            long start = -1;
            for (Element w : elements(line, "word")) {
                long t = parseLong(childText(w, "starttime"));
                if (t >= 0 && (start < 0 || t < start)) {
                    start = t;
                }
            }
            if (start >= 0) {
                lines.add(new Lrc.Line(start, text));
            }
        }
        return Lrc.build(lines);
    }

    // ---- TTML（Apple Music 形式。Unison が使う） ----

    /** {@code <p begin="0:01.652">} ごとに 1 行。背景コーラス・訳・ローマ字の span は外す。 */
    public static String ttmlToLrc(String xml) {
        Document d = parse(xml);
        if (d == null) {
            return null;
        }
        List<Lrc.Line> lines = new ArrayList<>();
        for (Element p : elements(d, "p")) {
            long begin = parseTime(p.getAttribute("begin"));
            if (begin < 0) {
                // 行に時刻が無ければ最初の span の時刻を使う
                for (Element s : elements(p, "span")) {
                    begin = parseTime(s.getAttribute("begin"));
                    if (begin >= 0) {
                        break;
                    }
                }
            }
            String text = mainText(p).replaceAll("\\s+", " ").trim();
            if (begin >= 0 && !text.isEmpty()) {
                lines.add(new Lrc.Line(begin, text));
            }
        }
        return Lrc.build(lines);
    }

    private static String mainText(Node n) {
        StringBuilder sb = new StringBuilder();
        NodeList kids = n.getChildNodes();
        for (int k = 0; k < kids.getLength(); k++) {
            Node c = kids.item(k);
            if (c.getNodeType() == Node.TEXT_NODE || c.getNodeType() == Node.CDATA_SECTION_NODE) {
                sb.append(c.getNodeValue());
            } else if (c.getNodeType() == Node.ELEMENT_NODE) {
                String role = ((Element) c).getAttribute("ttm:role");
                if (role.startsWith("x-")) {
                    continue; // x-bg / x-translation / x-roman
                }
                sb.append(mainText(c));
            }
        }
        return sb.toString();
    }

    /** "1:02.345" / "0:01:02.3" / "62.345" / "62.3s" / "62345ms" → ミリ秒。読めなければ -1。 */
    static long parseTime(String s) {
        if (s == null) {
            return -1;
        }
        String t = s.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) {
            return -1;
        }
        try {
            if (t.endsWith("ms")) {
                return Math.round(Double.parseDouble(t.substring(0, t.length() - 2)));
            }
            if (t.endsWith("s")) {
                return Math.round(Double.parseDouble(t.substring(0, t.length() - 1)) * 1000.0);
            }
            String[] parts = t.split(":");
            double sec = 0;
            for (String part : parts) {
                sec = sec * 60 + Double.parseDouble(part);
            }
            return Math.round(sec * 1000.0);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static long parseLong(String s) {
        if (s == null) {
            return -1;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
