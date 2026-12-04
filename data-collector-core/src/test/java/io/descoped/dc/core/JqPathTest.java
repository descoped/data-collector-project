package io.descoped.dc.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.core.document.JqPathParser;
import net.thisptr.jackson.jq.BuiltinFunctionLoader;
import net.thisptr.jackson.jq.JsonQuery;
import net.thisptr.jackson.jq.Scope;
import net.thisptr.jackson.jq.Versions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JqPathTest {

    String json404withResponseError = "{" +
            "  \"kode\": \"SP-002\"," +
            "  \"melding\": \"identifikator har ugyldig format. Forventet en personidentifikator på 11 siffer\"," +
            "  \"korrelasjonsid\": \"b0e88d88ab83b3cd417d2ee88a696afb\" " +
            "}";

    @Test
    void testJacksonJQ() throws JsonProcessingException {
        ObjectMapper mapper = JsonParser.createJsonParser().mapper();
        Scope rootScope = Scope.newEmptyScope();
        BuiltinFunctionLoader.getInstance().loadFunctions(Versions.JQ_1_6, rootScope);

        Scope childScope = Scope.newChildScope(rootScope);
        JsonNode in = mapper.readTree(json404withResponseError);
        JsonQuery query = JsonQuery.compile(".kode", Versions.JQ_1_6);
        List<JsonNode> out = new ArrayList<>();
        query.apply(childScope, in, out::add);
        System.out.printf("result: %s", out);
        assertEquals("SP-002", out.get(0).textValue());
    }

    @Test
    void testJqDocumentParser() {
        DocumentParserFeature parser = new JqPathParser();
        ObjectNode serialized = (ObjectNode) parser.deserialize(json404withResponseError.getBytes());
        byte[] deserialized = parser.serialize(serialized);
        assertEquals(serialized.toString(), new String(deserialized));
    }
}
