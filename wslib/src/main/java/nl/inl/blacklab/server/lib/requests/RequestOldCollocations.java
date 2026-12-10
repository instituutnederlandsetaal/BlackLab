package nl.inl.blacklab.server.lib.requests;

import nl.inl.blacklab.search.indexmetadata.Annotation;
import nl.inl.blacklab.search.indexmetadata.MatchSensitivity;
import nl.inl.blacklab.search.results.hitresults.ContextSize;

/** Request for (old) collocations (term frequencies in context around hits)
 */
public record RequestOldCollocations(RequestHits requestHits, ContextSize contextSize, MatchSensitivity sensitivity) {
    public static RequestOldCollocations fromHitsRequest(RequestHits reqHits) {
        Annotation annotation = reqHits.searchField().mainAnnotation();
        MatchSensitivity sensitivity = reqHits.sensitivity();
        if (sensitivity == null)
            sensitivity = annotation.hasSensitivity(MatchSensitivity.INSENSITIVE) ?
                    MatchSensitivity.INSENSITIVE : MatchSensitivity.SENSITIVE;
        return new RequestOldCollocations(reqHits, reqHits.contextSettings().size(), sensitivity);
    }
}
