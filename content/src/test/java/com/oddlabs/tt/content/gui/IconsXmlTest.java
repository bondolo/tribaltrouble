package com.oddlabs.tt.content.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Document;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXParseException;

/// DTD validation and element-lookup smoke tests for GUI atlas XML descriptors.
@NullMarked
final class IconsXmlTest {

  @Test
  void iconsXmlValidatesAgainstDtdWithoutErrorsOrWarnings() throws Exception {
    Document doc = parseWithStrictDtd("/gui/icons.xml");
    assertEquals(0, doc.getElementsByTagName("watch").getLength());
    assertEquals(1, doc.getElementsByTagName("vikings_chieftain_icon").getLength());
    assertEquals(1, doc.getElementsByTagName("natives_magic1_icon").getLength());
    assertEquals(1, doc.getElementsByTagName("infinite").getLength());
  }

  @ParameterizedTest
  @ValueSource(strings = {"/gui/viking_campaign.xml", "/gui/native_campaign.xml"})
  void campaignXmlValidatesAgainstDtdWithMapAndPortraits(String resourcePath) throws Exception {
    Document doc = parseWithStrictDtd(resourcePath);
    assertEquals(1, doc.getElementsByTagName("map").getLength(), resourcePath + " missing <map>");
    for (int i = 0; i < 9; i++) {
      assertEquals(1, doc.getElementsByTagName("face" + i).getLength(), resourcePath + " missing <face" + i + ">");
    }
  }

  private static Document parseWithStrictDtd(String resourcePath) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setValidating(true);
    DocumentBuilder builder = factory.newDocumentBuilder();
    builder.setErrorHandler(
        new ErrorHandler() {
          @Override
          public void warning(SAXParseException e) throws SAXParseException {
            throw e;
          }

          @Override
          public void error(SAXParseException e) throws SAXParseException {
            throw e;
          }

          @Override
          public void fatalError(SAXParseException e) throws SAXParseException {
            throw e;
          }
        });
    try (InputStream in = IconsXmlTest.class.getResourceAsStream(resourcePath)) {
      assertNotNull(in, resourcePath + " must be present on classpath");
      return builder.parse(in);
    }
  }
}
