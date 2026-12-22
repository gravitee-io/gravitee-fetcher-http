/*
 * Copyright © 2015 The Gravitee team (http://gravitee.io)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.gravitee.fetcher.http;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.gravitee.fetcher.api.FetcherException;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpClient;
import io.vertx.core.internal.VertxInternal;
import io.vertx.core.net.NetServer;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * @author Nicolas GERAUD (nicolas <AT> graviteesource.com)
 * @author GraviteeSource Team
 */
class HttpFetcherTest {

    @RegisterExtension
    static WireMockExtension wiremock = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private Vertx vertx;

    @BeforeEach
    void setUp() {
        vertx = Vertx.vertx();
    }

    @AfterEach
    void tearDown() throws Exception {
        vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    @Test
    public void shouldGetExistingFile() throws Exception {
        wiremock.stubFor(get(urlEqualTo("/resource/to/fetch")).willReturn(aResponse().withStatus(200).withBody("Gravitee.io is awesome!")));

        HttpFetcherConfiguration httpFetcherConfiguration = new HttpFetcherConfiguration();
        httpFetcherConfiguration.setUrl(wiremock.baseUrl() + "/resource/to/fetch");
        HttpFetcher httpFetcher = new HttpFetcher(httpFetcherConfiguration);
        ReflectionTestUtils.setField(httpFetcher, "httpClientTimeout", 10_000);
        httpFetcher.setVertx(vertx);
        InputStream is = httpFetcher.fetch().getContent();
        assertThat(is).isNotNull();
        BufferedReader br = new BufferedReader(new InputStreamReader(is));
        String line;
        String content = "";
        while ((line = br.readLine()) != null) {
            content += line;
            assertThat(line).isNotNull();
        }
        br.close();
        assertThat(content).contains("awesome");
    }

    @Test
    public void shouldGetInexistingFile() throws Exception {
        wiremock.stubFor(get(urlEqualTo("/resource/to/fetch")).willReturn(aResponse().withStatus(404)));
        HttpFetcherConfiguration httpFetcherConfiguration = new HttpFetcherConfiguration();
        httpFetcherConfiguration.setUrl(wiremock.baseUrl() + "/resource/to/fetch");
        HttpFetcher httpFetcher = new HttpFetcher(httpFetcherConfiguration);
        httpFetcher.setVertx(vertx);
        InputStream is = null;
        try {
            is = httpFetcher.fetch().getContent();
            fail("should not happen");
        } catch (FetcherException fetcherException) {
            assertThat(fetcherException.getMessage()).contains("Unable to fetch");
            assertThat(is).isNull();
        }
    }

    @Test
    void should_not_expose_remote_status_line_in_error() {
        wiremock.stubFor(
            get(urlEqualTo("/resource/to/fetch")).willReturn(aResponse().withStatus(500).withStatusMessage("internal-build-1.2.3"))
        );

        HttpFetcher httpFetcher = fetcher(10_000);

        assertThatThrownBy(httpFetcher::fetch)
            .isInstanceOf(FetcherException.class)
            .hasMessage("Unable to fetch Http content")
            // What the log gets
            .cause()
            .hasMessage("Status code: 500. Message: internal-build-1.2.3");
    }

    @Test
    void should_not_expose_the_connection_error() {
        HttpFetcherConfiguration configuration = new HttpFetcherConfiguration();
        // Nothing listens there
        configuration.setUrl("http://localhost:1/resource/to/fetch");
        HttpFetcher httpFetcher = new HttpFetcher(configuration);
        ReflectionTestUtils.setField(httpFetcher, "httpClientTimeout", 5_000);
        httpFetcher.setVertx(vertx);

        assertThatThrownBy(httpFetcher::fetch).isInstanceOf(FetcherException.class).hasMessage("Unable to fetch Http content");
    }

    // The Management API deletes a page whose refresh fails with a ResourceNotFoundException
    @Test
    void should_not_tell_a_missing_file_apart() {
        wiremock.stubFor(get(urlEqualTo("/resource/to/fetch")).willReturn(aResponse().withStatus(404)));

        assertThatThrownBy(fetcher(10_000)::fetch).isExactlyInstanceOf(FetcherException.class).hasMessage("Unable to fetch Http content");
    }

    @Test
    void should_expose_original_cause_instead_of_async_wrapper_when_fetch_fails() {
        wiremock.stubFor(get(urlEqualTo("/resource/to/fetch")).willReturn(aResponse().withStatus(404)));

        HttpFetcher httpFetcher = fetcher(10_000);

        assertThatThrownBy(httpFetcher::fetch)
            .isInstanceOf(FetcherException.class)
            .hasCauseInstanceOf(FetcherException.class)
            .cause()
            .isNotInstanceOf(ExecutionException.class);
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    void should_fail_fast_when_connection_is_closed_while_reading_response() {
        wiremock.stubFor(get(urlEqualTo("/resource/to/fetch")).willReturn(aResponse().withFault(Fault.RANDOM_DATA_THEN_CLOSE)));

        HttpFetcher httpFetcher = fetcher(10_000);

        assertThatThrownBy(httpFetcher::fetch).isInstanceOf(FetcherException.class);
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    void should_fail_when_connection_stalls_while_reading_body() {
        wiremock.stubFor(
            get(urlEqualTo("/resource/to/fetch")).willReturn(
                aResponse().withStatus(200).withBody("Gravitee.io is awesome!").withChunkedDribbleDelay(20, 20_000)
            )
        );

        HttpFetcher httpFetcher = fetcher(500);

        assertThatThrownBy(httpFetcher::fetch).isInstanceOf(FetcherException.class);
    }

    @Test
    void should_reuse_one_http_client_across_fetches() throws Exception {
        wiremock.stubFor(get(urlEqualTo("/resource/to/fetch")).willReturn(aResponse().withStatus(200).withBody("ok")));
        wiremock.stubFor(get(urlEqualTo("/missing")).willReturn(aResponse().withStatus(404)));

        for (int i = 0; i < 10; i++) {
            fetcher(10_000).fetch();
            assertThatThrownBy(fetcher("/missing", 10_000)::fetch).isInstanceOf(FetcherException.class);
        }

        assertThat(registeredHttpClients()).isEqualTo(1);
    }

    @Test
    void should_not_share_a_client_between_fetches_with_and_without_system_proxy() throws Exception {
        wiremock.stubFor(get(urlEqualTo("/resource/to/fetch")).willReturn(aResponse().withStatus(200).withBody("ok")));
        fetcher(10_000).fetch();

        HttpFetcher proxied = fetcher("/resource/to/fetch", 10_000);
        ((HttpFetcherConfiguration) proxied.getConfiguration()).setUseSystemProxy(true);
        ReflectionTestUtils.setField(proxied, "httpClientProxyType", "HTTP");
        ReflectionTestUtils.setField(proxied, "httpClientProxyHttpHost", "localhost");
        // Nothing listens there: the fetch fails, but only after its client has been built.
        ReflectionTestUtils.setField(proxied, "httpClientProxyHttpPort", 1);
        assertThatThrownBy(proxied::fetch).isInstanceOf(FetcherException.class);

        assertThat(registeredHttpClients()).isEqualTo(2);
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    void should_use_https_proxy_and_port_for_an_upper_case_https_scheme() throws Exception {
        CompletableFuture<String> proxyRequestLine = new CompletableFuture<>();
        NetServer httpsProxy = vertx
            .createNetServer()
            .connectHandler(socket ->
                socket.handler(buffer -> {
                    proxyRequestLine.complete(buffer.toString().lines().findFirst().orElse(""));
                    socket.close();
                })
            )
            .listen(0)
            .toCompletionStage()
            .toCompletableFuture()
            .get(10, TimeUnit.SECONDS);

        HttpFetcherConfiguration configuration = new HttpFetcherConfiguration();
        configuration.setUrl("HTTPS://gravitee.invalid/resource/to/fetch");
        configuration.setUseSystemProxy(true);
        HttpFetcher httpFetcher = new HttpFetcher(configuration);
        ReflectionTestUtils.setField(httpFetcher, "httpClientTimeout", 5_000);
        ReflectionTestUtils.setField(httpFetcher, "httpClientProxyType", "HTTP");
        ReflectionTestUtils.setField(httpFetcher, "httpClientProxyHttpHost", "localhost");
        // Nothing listens there: picking the HTTP proxy fails without reaching the HTTPS one.
        ReflectionTestUtils.setField(httpFetcher, "httpClientProxyHttpPort", 1);
        ReflectionTestUtils.setField(httpFetcher, "httpClientProxyHttpsHost", "localhost");
        ReflectionTestUtils.setField(httpFetcher, "httpClientProxyHttpsPort", httpsProxy.actualPort());
        httpFetcher.setVertx(vertx);

        assertThatThrownBy(httpFetcher::fetch).isInstanceOf(FetcherException.class);
        assertThat(proxyRequestLine.get(5, TimeUnit.SECONDS)).startsWith("CONNECT gravitee.invalid:443 ");
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void should_release_the_connection_of_a_non_200_response_without_waiting_for_its_body() throws Exception {
        wiremock.stubFor(
            get(urlEqualTo("/slow-error")).willReturn(
                aResponse().withStatus(500).withBody("x".repeat(200_000)).withChunkedDribbleDelay(100, 20_000)
            )
        );
        wiremock.stubFor(get(urlEqualTo("/resource/to/fetch")).willReturn(aResponse().withStatus(200).withBody("ok")));

        // Enough failures to take every connection of the pool if their bodies kept them busy.
        for (int i = 0; i < 20; i++) {
            assertThatThrownBy(fetcher("/slow-error", 3_000)::fetch).isInstanceOf(FetcherException.class);
        }

        assertThat(fetcher(3_000).fetch().getContent()).isNotNull();
    }

    @Test
    void should_not_share_a_client_between_fetches_with_different_timeouts() throws Exception {
        wiremock.stubFor(get(urlEqualTo("/resource/to/fetch")).willReturn(aResponse().withStatus(200).withBody("ok")));

        fetcher(10_000).fetch();
        fetcher(5_000).fetch();

        assertThat(registeredHttpClients()).isEqualTo(2);
    }

    /**
     * Vert.x keeps every client it creates in the private {@code children} map of its owner's close future, and
     * only releases them when that owner closes. Counting them is the only way to observe from a test that a
     * client is retained for the whole life of the node rather than released after the call that created it.
     */
    private long registeredHttpClients() throws Exception {
        Object closeFuture = ((VertxInternal) vertx).closeFuture();
        Field childrenField = closeFuture.getClass().getDeclaredField("children");
        childrenField.setAccessible(true);
        Map<?, ?> children = (Map<?, ?>) childrenField.get(closeFuture);
        return children == null ? 0 : children.keySet().stream().filter(HttpClient.class::isInstance).count();
    }

    private HttpFetcher fetcher(int timeoutMs) {
        return fetcher("/resource/to/fetch", timeoutMs);
    }

    private HttpFetcher fetcher(String path, int timeoutMs) {
        HttpFetcherConfiguration configuration = new HttpFetcherConfiguration();
        configuration.setUrl(wiremock.baseUrl() + path);
        HttpFetcher httpFetcher = new HttpFetcher(configuration);
        ReflectionTestUtils.setField(httpFetcher, "httpClientTimeout", timeoutMs);
        httpFetcher.setVertx(vertx);
        return httpFetcher;
    }
}
