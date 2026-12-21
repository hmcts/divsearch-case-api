package uk.gov.hmcts.reform.divsearch.lookup;

import java.util.Optional;
import uk.gov.hmcts.reform.divsearch.ccd.model.SourceCase;

public interface SourceCaseLookup {
    /**
     * Returns the matched source case, or empty when there is no match.
     *
     * @throws UnavailableException if the lookup cannot currently establish an outcome
     */
    Optional<SourceCase> find(String reference);

    class UnavailableException extends RuntimeException {
    }
}
