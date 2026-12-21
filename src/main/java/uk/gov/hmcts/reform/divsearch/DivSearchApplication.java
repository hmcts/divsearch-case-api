package uk.gov.hmcts.reform.divsearch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(
    scanBasePackages = {"uk.gov.hmcts.reform.divsearch", "uk.gov.hmcts.ccd.sdk"},
    excludeName = "uk.gov.hmcts.reform.ccd.client.CoreCaseDataClientAutoConfiguration"
)
public class DivSearchApplication {

    public static void main(String[] args) {
        SpringApplication.run(DivSearchApplication.class, args);
    }
}
