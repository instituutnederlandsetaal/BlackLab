package nl.inl.blacklab.indexers.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import nl.inl.blacklab.indexers.config.process.ProcessingStep;
import nl.inl.blacklab.plugins.ProcessingInstruction;
import nl.inl.util.XPathUtil;

/** Configuration for linked document link values. */
public class ConfigLinkValue {

    /** XPath to find value */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String valuePath;

    /** Fixed value to link to, instead of deriving it from valuePath */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String value;

    /** Field name to get from Lucene doc */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String valueField;

    /** Operations to perform on this value, if any */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private final List<ConfigProcessStep> process = new ArrayList<>();

    @JsonIgnore
    ProcessingStep processSteps = ProcessingInstruction.identity();

    void validate(InputFormatMessages messages) {
        if (valuePath == null && value == null && valueField == null)
            messages.error("Link value must have either valuePath, value or valueField");
        if (valuePath != null && value != null)
            messages.error("Link value may only define one of valuePath or value");
        int defined = (valuePath != null ? 1 : 0) + (value != null ? 1 : 0) + (valueField != null ? 1 : 0);
        if (defined > 1)
            messages.error("Link value may only define one of valuePath, value or valueField");
        for (ConfigProcessStep step : process) {
            step.validate(messages);
        }
    }

    public String getValuePath() {
        return valuePath;
    }

    public String getValue() {
        return value;
    }

    @JsonIgnore
    public String getValueXPath() {
        if (valuePath != null)
            return valuePath;
        return value != null ? XPathUtil.fixedStringToXpath(value) : null;
    }

    public void setValue(String value) {
        this.value = value;
    }

    public void setValuePath(String valuePath) {
        this.valuePath = valuePath;
    }

    public String getValueField() {
        return valueField;
    }

    public void setValueField(String valueField) {
        this.valueField = valueField;
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<ConfigProcessStep> getProcess() {
        return Collections.unmodifiableList(process);
    }

    @JsonIgnore
    public ProcessingStep getCompiledProcessSteps() {
        // We don't synchronize reads, as processSteps is only set once when config is read
        return processSteps;
    }

    public void setProcess(List<ConfigProcessStep> p) {
        process.clear();
        process.addAll(p);
        processSteps = ProcessingInstruction.fromConfig(process);
    }

    @Override
    public String toString() {
        return "ConfigLinkValue [valuePath=" + valuePath + "]";
    }

}
