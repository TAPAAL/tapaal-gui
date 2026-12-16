package dk.aau.cs.io;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

public class XmlUtil {
    /**
     * A factory for parsing nets and queries from files, which may come from anywhere: no external DTD, schema or
     * entity is read (no file or URL is fetched) and entity references are not expanded. A DOCTYPE is still allowed,
     * so files of older TAPAAL versions that have one load as before.
     */
    public static DocumentBuilderFactory safeDocumentBuilderFactory() {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        try {
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        } catch (javax.xml.parsers.ParserConfigurationException e) {
            // a parser without these features: the attributes below still keep external files out
        }
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setExpandEntityReferences(false);
        factory.setXIncludeAware(false);
        return factory;
    }

    /**
     * Returns true if the given node is a descendant of a node with the given tag name.
     */
    public static boolean isDescendantOfTag(Node node, String tagName) {
        Node parent = node.getParentNode();
        while (parent != null) {
            if (parent.getNodeType() == Node.ELEMENT_NODE && 
                ((Element)parent).getTagName().equals(tagName)) {
                return true;
            }

            parent = parent.getParentNode();
        }

        return false;
    }
}
