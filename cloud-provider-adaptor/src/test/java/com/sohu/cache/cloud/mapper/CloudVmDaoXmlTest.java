package com.sohu.cache.cloud.mapper;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CloudVmDao 映射文件单元测试：锁定 updateSelective 的 update_time 赋值方式。
 *
 * <p>MySQL 在列被显式赋为当前值时会抑制 ON UPDATE CURRENT_TIMESTAMP，
 * 因此 update_time 必须显式赋 NOW()，否则每次补丁都不会推进该列。</p>
 */
public class CloudVmDaoXmlTest {

    @Test
    public void updateSelectiveAdvancesUpdateTimeWithNowFunction() throws Exception {
        String statement = findUpdateStatement("mapper/CloudVmDao.xml", "updateSelective");

        assertThat(statement).contains("update_time = NOW()");
        assertThat(statement).doesNotContain("update_time = update_time");
    }

    @Test
    public void updateSelectiveKeepsUpdateTimeAssignmentFirstForEmptyPatchValidity() throws Exception {
        String statement = findUpdateStatement("mapper/CloudVmDao.xml", "updateSelective");

        // 空补丁（所有 <if> 均不成立）时语句仍需合法：SET 子句至少包含 update_time 赋值
        assertThat(statement.trim()).startsWith("UPDATE cloud_vm");
        assertThat(statement).contains("update_time = NOW(),");
    }

    private static String findUpdateStatement(String resource, String id) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document document;
        try (InputStream in = CloudVmDaoXmlTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertThat(in).as("映射文件应存在于 classpath: " + resource).isNotNull();
            document = builder.parse(in);
        }
        NodeList updates = document.getElementsByTagName("update");
        for (int i = 0; i < updates.getLength(); i++) {
            Element element = (Element) updates.item(i);
            if (id.equals(element.getAttribute("id"))) {
                return textOf(element);
            }
        }
        throw new AssertionError("映射文件中不存在 id=" + id + " 的 update 语句: " + resource);
    }

    private static String textOf(Element element) {
        StringBuilder sb = new StringBuilder();
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                sb.append(child.getNodeValue());
            } else if (child.getNodeType() == Node.ELEMENT_NODE) {
                sb.append(textOf((Element) child));
            }
        }
        return sb.toString();
    }
}
