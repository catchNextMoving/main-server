package wcwdfu.weasel.search.api.response;

import java.util.List;

public record ChartSearchEngineVersionsResponse(
    String defaultVersion,
    List<EngineVersion> versions
) {

    public record EngineVersion(
        String version,
        String displayName,
        boolean selectable
    ) { }
}
