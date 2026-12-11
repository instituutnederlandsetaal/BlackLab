package nl.inl.blacklab.mocks;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import nl.inl.blacklab.indexers.config.ConfigAnnotatedField;
import nl.inl.blacklab.search.BlackLabIndex;
import nl.inl.blacklab.search.indexmetadata.AnnotatedField;
import nl.inl.blacklab.search.indexmetadata.AnnotatedFields;
import nl.inl.blacklab.search.indexmetadata.Annotation;
import nl.inl.blacklab.search.indexmetadata.AnnotationGroups;
import nl.inl.blacklab.search.indexmetadata.CustomProps;
import nl.inl.blacklab.search.indexmetadata.Field;
import nl.inl.blacklab.search.indexmetadata.IndexMetadata;
import nl.inl.blacklab.search.indexmetadata.MetadataField;
import nl.inl.blacklab.search.indexmetadata.MetadataFieldGroup;
import nl.inl.blacklab.search.indexmetadata.MetadataFields;
import nl.inl.blacklab.search.results.CorpusSize;

public class MockIndexMetadata implements IndexMetadata {

    private final AnnotatedFields annotatedFields;

    private final MetadataFields metadataFields;
    
    private final FreezeStatus frozen = new FreezeStatus();

    public MockIndexMetadata(BlackLabIndex index) {
        List<Annotation> annot = Arrays.asList(new MockAnnotation("word"), new MockAnnotation("lemma"), new MockAnnotation("pos"));
        MockAnnotatedField contents = new MockAnnotatedField(index, "contents", annot);
        annot = Arrays.asList(new MockAnnotation("word"), new MockAnnotation("lemma"), new MockAnnotation("pos"));
        MockAnnotatedField contents2 = new MockAnnotatedField(index, "contents2", annot);
        List<AnnotatedField> fields = List.of(contents, contents2);
        this.annotatedFields = new AnnotatedFields() {

            @Override
            public Stream<AnnotatedField> stream() {
                return fields.stream();
            }

            @Override
            public AnnotatedField main() {
                return fields.get(0);
            }

            @Override
            public Iterator<AnnotatedField> iterator() {
                return fields.iterator();
            }

            @Override
            public AnnotatedField get(String fieldName) {
                return fields.stream().filter(f -> f.name().equals(fieldName)).findFirst().orElse(null);
            }

            @Override
            public boolean exists(String fieldName) {
                return fields.stream().anyMatch(f -> f.name().equals(fieldName));
            }

            @Override
            public AnnotationGroups annotationGroups(String fieldName) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void addFromConfig(ConfigAnnotatedField config) {
                throw new UnsupportedOperationException();
            }
        };
        List<MetadataField> metas = List.of(new MockMetadataField("author"));
        this.metadataFields = new MetadataFields() {

            @Override
            public Iterator<MetadataField> iterator() {
                return metas.iterator();
            }

            @Override
            public String defaultAnalyzerName() {
                return "";
            }

            @Override
            public Stream<MetadataField> stream() {
                return metas.stream();
            }

            @Override
            public MetadataField get(String fieldName) {
                return metas.stream().filter(f -> f.name().equals(fieldName)).findFirst().orElse(null);
            }

            @Override
            public Map<String, ? extends MetadataFieldGroup> groups() {
                return Map.of();
            }

            @Override
            public MetadataField pidField() {
                throw new UnsupportedOperationException();
            }

            @Override
            public boolean exists(String name) {
                return metas.stream().anyMatch(m -> m.name().equals(name));
            }

            @Override
            public List<String> names() {
                return metas.stream().map(Field::name).toList();
            }

            @Override
            public List<MetadataField> toList() {
                return metas;
            }

            @Override
            public boolean anyOccurInFragments() {
                return false;
            }
        };
    }

    @Override
    public AnnotatedFields annotatedFields() {
        return annotatedFields;
    }

    @Override
    public MetadataFields metadataFields() {
        return metadataFields;
    }

    @Override
    public CustomProps custom() {
        return CustomProps.NONE;
    }

    @Override
    public boolean contentViewable() {
        return false;
    }

    @Override
    public String documentFormat() {
            throw new UnsupportedOperationException();
    }

    @Override
    public String documentFormatConfigFileContents() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String indexFormat() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String timeCreated() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String timeModified() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String indexBlackLabBuildTime() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String indexBlackLabVersion() {
        throw new UnsupportedOperationException();
    }

    @Override
    public String indexBlackLabScmRevision() {
        throw new UnsupportedOperationException();
    }

    @Override
    public long tokenCount() {
        return 0;
    }

    @Override
    public Map<String, CorpusSize.Count> countPerField() {
        long documents = documentCount();
        return Map.of(mainAnnotatedField().name(), new CorpusSize.Count(documents, tokenCount()));
    }

    @Override
    public int documentCount() {
        return 0;
    }

    @Override
    public boolean isNewIndex() {
        return false;
    }

    @Override
    public boolean freeze() {
        return frozen.freeze();
    }

    @Override
    public boolean isFrozen() {
        return frozen.isFrozen();
    }

    @Override
    public String indexFlag(String name) {
        return "";
    }
}
