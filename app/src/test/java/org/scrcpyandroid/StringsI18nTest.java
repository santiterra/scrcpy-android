package org.scrcpyandroid;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Enforces the AGENTS.md i18n rule: values/strings.xml (EN) and
 * values-es/strings.xml (ES) must keep translatable keys, string-array lengths,
 * and format placeholders (%1$s, %1$d, etc.) 100% in sync.
 */
public class StringsI18nTest {

    private static final Pattern FORMAT_SPECIFIER =
            Pattern.compile("%(?:(\\d+)\\$)?[-#+ 0,(]*\\d*(?:\\.\\d+)?[a-zA-Z]");

    private static File resolveResFile(String relativePath) {
        File direct = new File("src/main/res/" + relativePath);
        if (direct.isFile()) {
            return direct;
        }
        File fromRoot = new File("app/src/main/res/" + relativePath);
        assertTrue("Could not find resource file: " + relativePath, fromRoot.isFile());
        return fromRoot;
    }

    private static Document parseXml(File file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        return factory.newDocumentBuilder().parse(file);
    }

    private static Map<String, String> readStrings(Document doc, boolean includeNonTranslatable) {
        Map<String, String> result = new LinkedHashMap<>();
        NodeList nodes = doc.getElementsByTagName("string");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            if (!includeNonTranslatable && "false".equals(el.getAttribute("translatable"))) {
                continue;
            }
            result.put(el.getAttribute("name"), el.getTextContent());
        }
        return result;
    }

    private static Map<String, Integer> readStringArraySizes(Document doc, boolean includeNonTranslatable) {
        Map<String, Integer> result = new LinkedHashMap<>();
        NodeList nodes = doc.getElementsByTagName("string-array");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            if (!includeNonTranslatable && "false".equals(el.getAttribute("translatable"))) {
                continue;
            }
            result.put(el.getAttribute("name"), el.getElementsByTagName("item").getLength());
        }
        return result;
    }

    private static List<String> extractPlaceholders(String value) {
        List<String> placeholders = new ArrayList<>();
        Matcher matcher = FORMAT_SPECIFIER.matcher(value);
        while (matcher.find()) {
            placeholders.add(matcher.group());
        }
        Collections.sort(placeholders);
        return placeholders;
    }

    @Test
    public void enAndEsStringKeysAndPlaceholdersAreInSync() throws Exception {
        Document enDoc = parseXml(resolveResFile("values/strings.xml"));
        Document esDoc = parseXml(resolveResFile("values-es/strings.xml"));

        Map<String, String> enStrings = readStrings(enDoc, false);
        Map<String, String> esStrings = readStrings(esDoc, true);

        Set<String> missingInEs = new TreeSet<>(enStrings.keySet());
        missingInEs.removeAll(esStrings.keySet());
        assertEquals("Keys missing in values-es/strings.xml", Collections.emptySet(), missingInEs);

        Set<String> extraInEs = new TreeSet<>(esStrings.keySet());
        extraInEs.removeAll(enStrings.keySet());
        assertEquals("Extra or non-translatable keys in values-es/strings.xml",
                Collections.emptySet(), extraInEs);

        for (Map.Entry<String, String> entry : enStrings.entrySet()) {
            String key = entry.getKey();
            List<String> enPlaceholders = extractPlaceholders(entry.getValue());
            List<String> esPlaceholders = extractPlaceholders(esStrings.get(key));
            assertEquals("Format placeholders mismatch for key '" + key + "'",
                    enPlaceholders, esPlaceholders);
        }
    }

    @Test
    public void enAndEsStringArraysAreInSync() throws Exception {
        Document enDoc = parseXml(resolveResFile("values/strings.xml"));
        Document esDoc = parseXml(resolveResFile("values-es/strings.xml"));

        Map<String, Integer> enArrays = readStringArraySizes(enDoc, false);
        Map<String, Integer> esArrays = readStringArraySizes(esDoc, true);

        assertEquals("Translatable string-array keys mismatch", enArrays.keySet(), esArrays.keySet());
        for (Map.Entry<String, Integer> entry : enArrays.entrySet()) {
            String key = entry.getKey();
            assertEquals("Item count mismatch for string-array '" + key + "'",
                    entry.getValue(), esArrays.get(key));
        }
    }
}
