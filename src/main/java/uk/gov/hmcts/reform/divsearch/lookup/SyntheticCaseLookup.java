package uk.gov.hmcts.reform.divsearch.lookup;

import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import uk.gov.hmcts.reform.divsearch.ccd.model.Source;
import uk.gov.hmcts.reform.divsearch.ccd.model.SourceCase;

@Component
public class SyntheticCaseLookup implements SourceCaseLookup {
    private static final Map<String, Source> SAMPLE_CASES = Map.of(
        "1738669117186360", Source.CCD_NFD,
        "12345678901234", Source.FAMILYMAN
    );
    private final String errorReference;

    SyntheticCaseLookup(@Value("${divsearch.synthetic-lookup-error-reference:}") String errorReference) {
        this.errorReference = errorReference;
    }

    @Override
    public Optional<SourceCase> find(String reference) {
        if (reference.equals(errorReference)) {
            throw new UnavailableException();
        }
        Source source = SAMPLE_CASES.get(reference);
        if (source == null) {
            return Optional.empty();
        }
        var match = new SourceCase();
        match.setReference(reference);
        match.setSource(source);
        return Optional.of(match);
    }
}
