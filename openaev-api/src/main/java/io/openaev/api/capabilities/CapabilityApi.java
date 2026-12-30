package io.openaev.api.capabilities;

import io.openaev.aop.AccessControl;
import io.openaev.context.TxCtx;
import io.openaev.database.model.CapabilityScope;
import io.openaev.rest.settings.PreviewFeature;
import io.openaev.service.PreviewFeatureService;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/capabilities")
public class CapabilityApi {

  // Clients keep a copy but must ask the server before reusing it (conditional request via ETag).
  private static final CacheControl REVALIDATE = CacheControl.noCache().cachePrivate();

  private final PreviewFeatureService previewFeatureService;
  private final Map<String, String> etagByTree = new ConcurrentHashMap<>();

  @Operation(
      summary = "Get the capability tree",
      description =
          "Returns the hierarchical tree of all capabilities. "
              + "Optionally filter by scope (PLATFORM or TENANT).")
  @Transactional
  @GetMapping
  // skipRBAC: the capability tree is static and the UI needs it for every signed-in user.
  @AccessControl(skipRBAC = true)
  public ResponseEntity<List<CapabilityOutput>> getCapabilities(
      TxCtx ctx, @RequestParam(required = false) CapabilityScope scope, WebRequest request) {
    Set<PreviewFeature> enabledFeatures =
        CapabilityTreeBuilder.featureGates().stream()
            .filter(previewFeatureService::isFeatureEnabled)
            .collect(Collectors.toUnmodifiableSet());
    String etag =
        etagByTree.computeIfAbsent(
            treeKey(scope, enabledFeatures), k -> etagOf(scope, enabledFeatures));
    if (request.checkNotModified(etag)) {
      return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
          .eTag(etag)
          .cacheControl(REVALIDATE)
          .build();
    }
    return ResponseEntity.ok()
        .eTag(etag)
        .cacheControl(REVALIDATE)
        .body(CapabilityTreeBuilder.buildTree(scope, enabledFeatures));
  }

  // The tree depends only on scope and enabled features, which stay fixed for the life of the JVM:
  //  // its ETag is hashed once per combination, and a release (new JVM) starts with fresh ETags.
  private static String treeKey(CapabilityScope scope, Set<PreviewFeature> enabledFeatures) {
    return scope
        + "|"
        + enabledFeatures.stream().map(Enum::name).sorted().collect(Collectors.joining(","));
  }

  private static String etagOf(CapabilityScope scope, Set<PreviewFeature> enabledFeatures) {
    String hash =
        DigestUtils.sha256Hex(CapabilityTreeBuilder.buildTree(scope, enabledFeatures).toString());
    return "\"" + hash + "\"";
  }
}
