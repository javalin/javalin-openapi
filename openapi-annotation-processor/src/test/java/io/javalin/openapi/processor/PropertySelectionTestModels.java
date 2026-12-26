package io.javalin.openapi.processor;

import io.javalin.openapi.OpenApiName;
import io.javalin.openapi.OpenApiByFields;
import java.util.List;
import java.util.Map;

@OpenApiByFields
class Envelope<T> {
    public int id;
    public int getId() { return id; }
    public List<Address> getAddresses() { return null; }
    public Map<String, Address> getIndex() { return null; }
    public int[] getIds() { return null; }
    public String[] getValues() { return null; }
}

class Address {
    public int getZip() { return 1; }
}

class FluentOpenApiNameDto {
    @OpenApiName("age")
    public int age() {
        return 1;
    }
}

record RecordWithExtraGetter(String id) {
    public String getDisplayName() {
        return "";
    }
}
