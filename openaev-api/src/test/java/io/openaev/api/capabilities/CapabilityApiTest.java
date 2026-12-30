package io.openaev.api.capabilities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.openaev.IntegrationTest;
import io.openaev.config.OpenAEVConfig;
import io.openaev.rest.settings.PreviewFeature;
import io.openaev.utils.mockUser.WithMockUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@WithMockUser(isAdmin = true)
@DisplayName("Capability API tests")
class CapabilityApiTest extends IntegrationTest {

  private static final String CAPABILITIES_URI = "/api/capabilities";

  @Autowired private MockMvc mvc;
  @Autowired private OpenAEVConfig openAEVConfig;
  @Autowired private CacheManager cacheManager;

  private String originalDevFeatures;

  @BeforeEach
  void setUp() {
    originalDevFeatures = openAEVConfig.getEnabledDevFeatures();
    openAEVConfig.setEnabledDevFeatures("");
    clearFeatureCache();
  }

  @AfterEach
  void tearDown() {
    openAEVConfig.setEnabledDevFeatures(originalDevFeatures);
    clearFeatureCache();
  }

  private void clearFeatureCache() {
    var cache = cacheManager.getCache("global");
    if (cache != null) {
      cache.clear();
    }
  }

  private String fetchEtag() throws Exception {
    MvcResult result = mvc.perform(get(CAPABILITIES_URI)).andReturn();
    return result.getResponse().getHeader(HttpHeaders.ETAG);
  }

  @Nested
  @DisplayName("Conditional requests")
  class ConditionalRequests {

    @Test
    @DisplayName("Should return the tree with an ETag and a revalidating Cache-Control")
    void given_no_condition_should_return_tree_with_etag_and_revalidate() throws Exception {
      // -- ACT & ASSERT --
      mvc.perform(get(CAPABILITIES_URI))
          .andExpect(status().isOk())
          .andExpect(header().exists(HttpHeaders.ETAG))
          .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache, private"));
    }

    @Test
    @DisplayName("Should return 304 with no body when If-None-Match matches the current ETag")
    void given_matching_etag_should_return_not_modified_without_body() throws Exception {
      // -- ARRANGE --
      String etag = fetchEtag();

      // -- ACT & ASSERT --
      MvcResult result =
          mvc.perform(get(CAPABILITIES_URI).header(HttpHeaders.IF_NONE_MATCH, etag))
              .andExpect(status().isNotModified())
              .andExpect(header().string(HttpHeaders.ETAG, etag))
              .andReturn();
      assertThat(result.getResponse().getContentAsString()).isEmpty();
    }

    @Test
    @DisplayName("Should return the full tree when If-None-Match is stale")
    void given_stale_etag_should_return_full_tree() throws Exception {
      // -- ACT & ASSERT --
      mvc.perform(get(CAPABILITIES_URI).header(HttpHeaders.IF_NONE_MATCH, "\"stale\""))
          .andExpect(status().isOk())
          .andExpect(header().exists(HttpHeaders.ETAG));
    }

    @Test
    @DisplayName("Should change the ETag when a feature flag flips, so the old copy is refused")
    void given_feature_flag_toggled_should_invalidate_previous_etag() throws Exception {
      // -- ARRANGE --
      String etagBefore = fetchEtag();

      // -- ACT --
      openAEVConfig.setEnabledDevFeatures(PreviewFeature.MARKING.getValue());
      clearFeatureCache();

      // -- ASSERT --
      mvc.perform(get(CAPABILITIES_URI).header(HttpHeaders.IF_NONE_MATCH, etagBefore))
          .andExpect(status().isOk())
          .andExpect(header().exists(HttpHeaders.ETAG));
      assertThat(fetchEtag()).isNotEqualTo(etagBefore);
    }
  }
}
