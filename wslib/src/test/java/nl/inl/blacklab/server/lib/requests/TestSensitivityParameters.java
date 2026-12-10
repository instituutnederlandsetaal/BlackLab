package nl.inl.blacklab.server.lib.requests;

import java.util.Map;

import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;

import nl.inl.blacklab.search.BlackLabIndex;
import nl.inl.blacklab.search.indexmetadata.AnnotatedField;
import nl.inl.blacklab.search.indexmetadata.Annotation;
import nl.inl.blacklab.search.indexmetadata.AnnotationSensitivity;
import nl.inl.blacklab.search.indexmetadata.MatchSensitivity;
import nl.inl.blacklab.server.config.BLSConfig;
import nl.inl.blacklab.server.exceptions.BadRequest;
import nl.inl.blacklab.server.lib.ParamUtil;
import nl.inl.blacklab.server.lib.QueryParams;
import nl.inl.blacklab.server.lib.QueryParamsMap;
import nl.inl.blacklab.webservice.WsParam;

public class TestSensitivityParameters {

    private QueryParams params(Map<WsParam, String> values, BlackLabIndex index) {
        return new QueryParamsMap(new QueryParams.CorpusRefByName("test", name -> index), values, null,
                new BLSConfig(), false);
    }

    @Test
    public void testParsingAndPrecedence() {
        Assert.assertNull(ParamUtil.sensitivity(params(Map.of(), null)));
        Assert.assertEquals(MatchSensitivity.SENSITIVE,
                ParamUtil.sensitivity(params(Map.of(WsParam.SENSITIVE, "true"), null)));
        Assert.assertEquals(MatchSensitivity.INSENSITIVE,
                ParamUtil.sensitivity(params(Map.of(WsParam.SENSITIVE, "false"), null)));
        for (String value : new String[] { "case_insensitive", "ci", "CI" }) {
            Assert.assertEquals(MatchSensitivity.CASE_INSENSITIVE, ParamUtil.sensitivity(params(
                    Map.of(WsParam.SENSITIVITY, value, WsParam.SENSITIVE, "true"), null)));
        }
        Assert.assertEquals(MatchSensitivity.DIACRITICS_INSENSITIVE,
                ParamUtil.sensitivity(params(Map.of(WsParam.SENSITIVITY, "di"), null)));
        BadRequest error = Assert.assertThrows(BadRequest.class,
                () -> ParamUtil.sensitivity(params(Map.of(WsParam.SENSITIVITY, "invalid"), null)));
        Assert.assertEquals("INVALID_SENSITIVITY", error.getBlsErrorCode());
    }

    @Test
    public void testFieldAndTermFrequencyRequests() {
        BlackLabIndex index = Mockito.mock(BlackLabIndex.class);
        AnnotatedField field = Mockito.mock(AnnotatedField.class);
        Annotation annotation = Mockito.mock(Annotation.class);
        AnnotationSensitivity ci = Mockito.mock(AnnotationSensitivity.class);
        Mockito.when(index.mainAnnotatedField()).thenReturn(field);
        Mockito.when(field.mainAnnotation()).thenReturn(annotation);
        Mockito.when(annotation.name()).thenReturn("word");
        Mockito.when(field.annotation("word")).thenReturn(annotation);
        Mockito.when(annotation.hasSensitivity(MatchSensitivity.CASE_INSENSITIVE)).thenReturn(true);
        Mockito.when(annotation.sensitivity(MatchSensitivity.CASE_INSENSITIVE)).thenReturn(ci);

        QueryParams params = params(Map.of(WsParam.SENSITIVITY, "ci"), index);
        Assert.assertEquals(MatchSensitivity.CASE_INSENSITIVE, RequestFieldInfo.fromParams(params).sensitivity());
        Assert.assertSame(ci, RequestTermFrequencies.fromParams(params).annotation());

        BadRequest error = Assert.assertThrows(BadRequest.class, () -> RequestTermFrequencies.fromParams(
                params(Map.of(WsParam.SENSITIVITY, "di"), index)));
        Assert.assertEquals("SENSITIVITY_NOT_FOUND", error.getBlsErrorCode());
    }
}
