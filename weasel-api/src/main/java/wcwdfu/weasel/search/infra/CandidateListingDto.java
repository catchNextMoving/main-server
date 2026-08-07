package wcwdfu.weasel.search.infra;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = false)
public record CandidateListingDto(
    String listingId,
    String symbol,
    String displayName,
    String assetClass,
    String exchange,
    String marketType,
    String instrumentType,
    String productForm,
    String dataProvider,
    String currency
) {

    public CandidateListingDto {
        assetClass = assetClass != null && "stock".equalsIgnoreCase(assetClass.trim())
            ? "equity"
            : assetClass;
    }
}
