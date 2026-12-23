package nl.inl.blacklab.search;

import java.io.IOException;
import java.io.StringWriter;

import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

import nl.inl.blacklab.plugins.param.PluginParams;
import nl.inl.blacklab.queryParser.corpusql.BcqlQueryLanguageParser;
import nl.inl.blacklab.search.lucene.SpanFilter;
import nl.inl.blacklab.search.textpattern.TextPattern;
import nl.inl.blacklab.search.textpattern.TextPatternPositionFilter;
import nl.inl.blacklab.search.textpattern.TextPatternRepetition;
import nl.inl.blacklab.search.textpattern.TextPatternSequence;
import nl.inl.blacklab.search.textpattern.TextPatternSerializerBcql;
import nl.inl.util.Json;

public class TestTextPatternSerialize {

    @BeforeClass
    public static void beforeClass() throws Exception {
        BlackLab.engine();
    }

    private static void assertRewritesTo(String expected, TextPattern pattern) throws IOException {
        StringWriter writer = new StringWriter();
        Json.getJaxbWriter(false).writeValue(writer, pattern);
        Assert.assertEquals(expected, writer.toString());
    }

    private static void assertRoundtrip(TextPattern pattern) throws IOException {
        // Serialize value
        StringWriter writer = new StringWriter();
        Json.getJaxbWriter().writeValue(writer, pattern);

        // Deserialize value
        TextPattern deserialized = Json.getJaxbReader().readValue(writer.toString(), TextPattern.class);

        // Check that they're the same
        Assert.assertEquals(pattern, deserialized);
    }

    private static void assertRoundtrip(String cqlQuery) throws IOException {
        assertRoundtrip(cqlQuery, false);
    }

    private static void assertRoundtrip(String cqlQuery, boolean checkSerializeToCql) throws IOException {
        BcqlQueryLanguageParser parser = new BcqlQueryLanguageParser(null, PluginParams.NONE);
        TextPattern pattern;
        pattern = parser.parseQuery(cqlQuery);
        assertRoundtrip(pattern);
        if (checkSerializeToCql)
            Assert.assertEquals(cqlQuery, TextPatternSerializerBcql.serialize(pattern));
    }

    @Test
    public void testSimple() throws IOException {
        TextPattern pattern = TextPattern.term("cow");
        String expected = """
                {"bcqlFragment":"\\"cow\\"","type":"compare","clauses":[\
                {"bcqlFragment":"_","type":"defval"},\
                {"bcqlFragment":"\\"cow\\"","type":"string","value":"cow"}\
                ],"operation":"="}""";
        assertRewritesTo(expected, pattern);
        assertRoundtrip(pattern);
    }

    @Test
    public void testSentence() throws IOException {
        TextPattern pattern = new TextPatternSequence(
                TextPatternRepetition.get(
                        TextPattern.term("lazy"),
                        1,
                        TextPattern.MAX_UNLIMITED
                ),
                TextPattern.term("cow"));
        String expected = """
                {"bcqlFragment":"\\"lazy\\"+ \\"cow\\"","type":"sequence","clauses":[\
                {"bcqlFragment":"\\"lazy\\"+","type":"repeat","clause":\
                {"bcqlFragment":"\\"lazy\\"","type":"compare","clauses":[\
                {"bcqlFragment":"_","type":"defval"},\
                {"bcqlFragment":"\\"lazy\\"","type":"string","value":"lazy"}],"operation":"="},"min":1},\
                {"bcqlFragment":"\\"cow\\"","type":"compare","clauses":[\
                {"bcqlFragment":"_","type":"defval"},\
                {"bcqlFragment":"\\"cow\\"","type":"string","value":"cow"}\
                ],"operation":"="}]}""";
        assertRewritesTo(expected, pattern);
        assertRoundtrip(pattern);
    }

    @Test
    public void testComplexCql() throws IOException {
        String pattern = "A:(\"the\" [lemma=\"quick\"]+) ([pos=\"adj\" & word!=\"yellow\"] (\"fox\" \"jumps\") \"over\") within B:</s>";
        assertRoundtrip(pattern);
    }

    @Test
    public void testRelationsCql() throws IOException {
        String pattern = "[pos=\"VERB\" & xpos = \".*tgw.*mv.*\"  & deprel=\"root\"] "+
                "-nsubj-> ([pos=\"NOUN\"] !-(det|nmod:poss)-> []); "+
                "-obj-> ([pos=\"NOUN\"] !-(det|nmod:poss)->[])";
        assertRoundtrip(pattern);
    }

    @Test
    public void testConstraints() throws IOException {
        String pattern = "A:[] \"or\" B:[] :: A.lemma = B.lemma & start(A) > end(B) & A.word = \"koe\"";
        assertRoundtrip(pattern);
    }

    @Test
    public void testIntRange() throws IOException {
        assertRoundtrip("[number=in[24,42]]");
        assertRoundtrip("<s number=\"1\"/>", true);
        assertRoundtrip("<s number=in[123,4567]/>");
    }

    @Test
    public void testCloseTag() throws IOException {
        //assertRoundtrip("[number=in[24,42]]");
        assertRoundtrip("\"it\" </s>", true);
        assertRoundtrip("<s number=in[123,4567]/>");
    }

    @Test
    public void testNegatedPositionFilter() throws IOException {
        assertRoundtrip("\"the\" !within <s/>", true);
        assertRoundtrip("<s/> !containing \"the\"", true);
    }

    @Test
    public void testPositionFilterWithoutBcql() throws IOException {
        TextPattern pattern = new TextPatternPositionFilter(TextPattern.term("the"), TextPattern.term("cat"),
                SpanFilter.STARTS_AT, false);
        assertRoundtrip(pattern);
    }
}
