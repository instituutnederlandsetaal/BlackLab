package nl.inl.util;

import org.junit.Assert;
import org.junit.Test;

public class TestXPathUtil {

    @Test
    public void testJoinXpathPreservesContextItemInExpression() {
        String valuePath = "if (./seg) then ./seg else .";

        Assert.assertEquals(valuePath, XPathUtil.joinXpath(null, valuePath));
    }

    @Test
    public void testJoinXpathTrimsTrailingSelfSteps() {
        Assert.assertEquals("a", XPathUtil.joinXpath("a/./"));
    }
}
