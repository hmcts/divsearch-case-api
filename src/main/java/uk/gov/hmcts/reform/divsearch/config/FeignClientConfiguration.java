package uk.gov.hmcts.reform.divsearch.config;

import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;
import uk.gov.hmcts.reform.ccd.client.CaseAccessApi;
import uk.gov.hmcts.reform.ccd.client.CaseAssignmentApi;
import uk.gov.hmcts.reform.divsearch.ccd.CcdApi;
import uk.gov.hmcts.reform.idam.client.IdamApi;

@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = {IdamApi.class, CcdApi.class, CaseAccessApi.class, CaseAssignmentApi.class})
class FeignClientConfiguration {
}
