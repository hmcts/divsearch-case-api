package uk.gov.hmcts.reform.divsearch.ccd;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.codec.Decoder;
import feign.jackson.JacksonDecoder;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import uk.gov.hmcts.reform.ccd.client.CoreCaseDataApi;
import uk.gov.hmcts.reform.ccd.client.model.CaseDataContent;

import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static uk.gov.hmcts.reform.authorisation.filters.ServiceAuthFilter.AUTHORISATION;

@FeignClient(
    name = "divsearch-ccd",
    primary = false,
    url = "${core_case_data.api.url}",
    configuration = CcdApi.FeignConfiguration.class
)
public interface CcdApi extends CoreCaseDataApi {
    @PostMapping(
        value = "/case-types/{caseType}/cases",
        headers = "experimental=true",
        produces = "application/vnd.uk.gov.hmcts.ccd-data-store-api.create-case.v2+json;charset=UTF-8",
        consumes = MediaType.APPLICATION_JSON_VALUE
    )
    CreatedCase createDraftOnBehalfOf(
        @RequestHeader(AUTHORIZATION) String userToken,
        @RequestHeader(AUTHORISATION) String serviceToken,
        @PathVariable("caseType") String caseType,
        @RequestBody OnBehalfOfCreation submission
    );

    @PostMapping(
        value = "/cases/{caseReference}/events",
        headers = "experimental=true",
        produces = "application/vnd.uk.gov.hmcts.ccd-data-store-api.create-event.v2+json;charset=UTF-8",
        consumes = MediaType.APPLICATION_JSON_VALUE
    )
    void submitDraftEvent(
        @RequestHeader(AUTHORIZATION) String userToken,
        @RequestHeader(AUTHORISATION) String serviceToken,
        @PathVariable("caseReference") String caseReference,
        @RequestBody CaseDataContent submission
    );

    record CreatedCase(String id) {
    }

    record OnBehalfOfCreation(
        @JsonUnwrapped CaseDataContent content,
        @JsonProperty("on_behalf_of_id") String requesterId
    ) {
    }

    class FeignConfiguration {
        // The child Feign client must declare its own configuration to preserve CCD's Jackson 2 decoder.
        @Bean
        @Primary
        Decoder feignDecoder(ObjectMapper objectMapper) {
            return new JacksonDecoder(objectMapper);
        }
    }
}
