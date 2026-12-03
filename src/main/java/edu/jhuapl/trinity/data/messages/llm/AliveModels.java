package edu.jhuapl.trinity.data.messages.llm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;

/**
 * @author Sean Phillips
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class AliveModels {
    //<editor-fold defaultstate="collapsed" desc="JSON Payload">
    /*
        {
            "data":[
                {"id":"intfloat/multilingual-e5-large"},
                {"id":"intfloat/e5-large-v2"},
                {"id":"BAAI/bge-large-en-v1.5"},
                {"id":"BAAI/bge-small-en-v1.5"},
                {"id":"WhereIsAI/UAE-Large-V1"},
                {"id":"openai/clip-vit-large-patch14"}
            ]
        }
     */
    //</editor-fold>

    private List<AiModel> data;

    public AliveModels() {
        data = new ArrayList<>();
    }

    /**
     * @return the data
     */
    public List<AiModel> getData() {
        return data;
    }

    /**
     * @param data the data to set
     */
    public void setData(List<AiModel> data) {
        this.data = data;
    }

}
