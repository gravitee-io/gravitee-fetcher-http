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

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.gravitee.fetcher.api.FetcherException;
import io.gravitee.node.api.Node;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServer;
import io.vertx.core.http.HttpServerOptions;
import io.vertx.core.net.NetServer;
import io.vertx.core.net.PfxOptions;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The host names used here end in .test, which never resolves: a fetch only succeeds if it connects to the address that
 * was checked.
 */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class HttpFetcher_DestinationTest {

    private static final String PUBLIC_ADDRESS = "203.0.113.10";

    @RegisterExtension
    static WireMockExtension wiremock = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private final List<String> resolvedHosts = new ArrayList<>();

    @TempDir
    Path certificates;

    private Vertx vertx;

    @BeforeEach
    void setUp() {
        vertx = Vertx.vertx();
        wiremock.stubFor(get(urlEqualTo("/docs")).willReturn(aResponse().withStatus(200).withBody("content")));
    }

    @AfterEach
    void tearDown() throws Exception {
        vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    @Test
    void should_refuse_a_url_resolving_to_a_private_address() {
        List<String> privateAddresses = List.of(
            "127.0.0.1",
            "0.0.0.0",
            "0.1.2.3",
            "10.0.0.1",
            "172.16.0.1",
            "172.31.255.255",
            "192.168.1.1",
            "169.254.169.254",
            "224.0.0.1",
            "::1",
            "::",
            "::ffff:127.0.0.1",
            "fc00::1",
            "fd12:3456::1",
            "fe80::1",
            "ff02::1",
            "100.64.0.1",
            "100.127.255.255",
            "64:ff9b::10.0.0.1",
            "64:ff9b::100.64.0.1",
            "2002:a00:1::1",
            "::10.0.0.1"
        );

        for (String address : privateAddresses) {
            HttpFetcher fetcher = restricted(fetcher("http://docs.test:" + wiremock.getPort() + "/docs", address));

            assertThatThrownBy(fetcher::fetch)
                .as(address)
                .isInstanceOf(FetcherException.class)
                .hasMessage("Unable to fetch Http content")
                .cause()
                .hasMessageStartingWith("The host resolves to a private address");
        }
        wiremock.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void should_accept_a_public_address() throws Exception {
        List<String> publicAddresses = List.of(
            PUBLIC_ADDRESS,
            "172.32.0.1",
            "100.0.0.1",
            "100.63.255.255",
            "100.128.0.1",
            "2001:db8::1",
            "64:ff9b::203.0.113.10",
            "2002:cb00:710a::1",
            "::203.0.113.10"
        );

        for (String address : publicAddresses) {
            assertThat(fetcher("http://docs.test/docs", address).isPrivate(InetAddress.getByName(address))).as(address).isFalse();
        }
    }

    @Test
    void should_refuse_a_name_with_one_private_address_among_public_ones() {
        HttpFetcher fetcher = restricted(fetcher("http://docs.test/docs", PUBLIC_ADDRESS, "127.0.0.1"));

        assertThatThrownBy(fetcher::fetch).cause().hasMessage("The host resolves to a private address: 127.0.0.1");
    }

    @Test
    void should_connect_to_the_address_that_was_checked() throws Exception {
        HttpFetcher fetcher = restricted(acceptingLoopback("http://docs.test:" + wiremock.getPort() + "/docs"));

        assertThat(contentOf(fetcher)).isEqualTo("content");
        assertThat(resolvedHosts).containsExactly("docs.test");
        wiremock.verify(getRequestedFor(urlEqualTo("/docs")).withHeader("Host", equalTo("docs.test:" + wiremock.getPort())));
    }

    @Test
    void should_keep_the_host_name_for_tls() throws Exception {
        CompletableFuture<String> serverName = new CompletableFuture<>();
        HttpServer server = vertx
            .createHttpServer(new HttpServerOptions().setSsl(true).setSni(true).setKeyCertOptions(certificateOf("docs.test")))
            .requestHandler(request -> {
                serverName.complete(request.connection().indicatedServerName());
                request.response().end("over tls");
            })
            .listen(0)
            .toCompletionStage()
            .toCompletableFuture()
            .get(10, TimeUnit.SECONDS);
        HttpFetcher fetcher = restricted(acceptingLoopback("https://docs.test:" + server.actualPort() + "/docs"));

        assertThat(contentOf(fetcher)).isEqualTo("over tls");
        assertThat(serverName.get(5, TimeUnit.SECONDS)).isEqualTo("docs.test");
    }

    // A scheduled refresh: the name was public when the page was saved, and is not anymore
    @Test
    void should_check_the_address_again_on_every_fetch() throws Exception {
        List<String> answers = new ArrayList<>(List.of("127.0.0.1", "10.0.0.1"));
        HttpFetcher fetcher = restricted(
            new HttpFetcher(configuration("http://docs.test:" + wiremock.getPort() + "/docs"), host ->
                new InetAddress[] { InetAddress.getByName(answers.remove(0)) }
            ) {
                @Override
                boolean isPrivate(InetAddress address) throws UnknownHostException {
                    return !address.isLoopbackAddress() && super.isPrivate(address);
                }
            }
        );

        assertThat(contentOf(fetcher)).isEqualTo("content");
        assertThatThrownBy(fetcher::fetch).cause().hasMessage("The host resolves to a private address: 10.0.0.1");
    }

    @Test
    void should_refuse_a_name_that_does_not_resolve() {
        HttpFetcher fetcher = restricted(
            new HttpFetcher(configuration("http://docs.test/docs"), host -> {
                throw new UnknownHostException(host);
            })
        );

        assertThatThrownBy(fetcher::fetch)
            .isInstanceOf(FetcherException.class)
            .hasMessage("Unable to fetch Http content")
            .hasCauseInstanceOf(UnknownHostException.class);
    }

    // java.net.URI gives no host for a name with an underscore
    @Test
    void should_refuse_a_url_without_a_valid_host() {
        HttpFetcher fetcher = fetcher("http://my_docs.test/docs", PUBLIC_ADDRESS);

        assertThatThrownBy(fetcher::fetch)
            .isInstanceOf(FetcherException.class)
            .hasMessage("Unable to fetch Http content")
            .cause()
            .hasMessage("The URL has no valid host");
    }

    @Test
    void should_fetch_from_a_private_address_without_looking_it_up_by_default() throws Exception {
        assertThat(contentOf(fetcher(wiremock.baseUrl() + "/docs", "127.0.0.1"))).isEqualTo("content");
        assertThat(resolvedHosts).isEmpty();
    }

    @Test
    void should_ignore_allow_from_private_when_a_whitelist_is_set() throws Exception {
        HttpFetcher fetcher = restricted(fetcher(wiremock.baseUrl() + "/docs", "127.0.0.1"));
        ReflectionTestUtils.setField(fetcher, "firstWhitelistedUrl", wiremock.baseUrl());

        assertThat(contentOf(fetcher)).isEqualTo("content");
        assertThat(resolvedHosts).isEmpty();
    }

    @Test
    void should_give_the_host_name_to_the_system_proxy() throws Exception {
        CompletableFuture<String> requestLine = new CompletableFuture<>();
        NetServer proxy = proxy(requestLine);
        HttpFetcher fetcher = restricted(proxied(fetcher("https://docs.test/docs", PUBLIC_ADDRESS), proxy));

        assertThatThrownBy(fetcher::fetch).isInstanceOf(FetcherException.class);
        assertThat(requestLine.get(5, TimeUnit.SECONDS)).startsWith("CONNECT docs.test:443 ");
    }

    @Test
    void should_not_reach_the_system_proxy_for_a_private_address() throws Exception {
        CompletableFuture<String> requestLine = new CompletableFuture<>();
        HttpFetcher fetcher = restricted(proxied(fetcher("https://docs.test/docs", "10.0.0.1"), proxy(requestLine)));

        assertThatThrownBy(fetcher::fetch).cause().hasMessage("The host resolves to a private address: 10.0.0.1");
        assertThat(requestLine).isNotDone();
    }

    @Test
    void should_read_the_import_settings_of_the_management_api() {
        HttpFetcher byDefault = autowired(Map.of());
        assertThat(ReflectionTestUtils.getField(byDefault, "allowFromPrivate")).isEqualTo(true);
        assertThat(ReflectionTestUtils.getField(byDefault, "firstWhitelistedUrl")).isNull();

        HttpFetcher configured = autowired(
            Map.of("imports.allow-from-private", "false", "imports.whitelist[0]", "https://docs.example.com")
        );
        assertThat(ReflectionTestUtils.getField(configured, "allowFromPrivate")).isEqualTo(false);
        assertThat(ReflectionTestUtils.getField(configured, "firstWhitelistedUrl")).isEqualTo("https://docs.example.com");
    }

    /** Made with the keytool of the JDK: Vert.x cannot generate one on Java 17 without another library. */
    private PfxOptions certificateOf(String host) throws Exception {
        Path keyStore = certificates.resolve(host + ".p12");
        Process keytool = new ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
            "-genkeypair",
            "-alias",
            "test",
            "-keyalg",
            "RSA",
            "-dname",
            "CN=" + host,
            "-ext",
            "SAN=dns:" + host,
            "-storetype",
            "PKCS12",
            "-storepass",
            "changeit",
            "-keystore",
            keyStore.toString()
        )
            .inheritIO()
            .start();
        assertThat(keytool.waitFor()).isZero();
        return new PfxOptions().setPath(keyStore.toString()).setPassword("changeit");
    }

    /** Built then autowired, as the Management API does. */
    private HttpFetcher autowired(Map<String, Object> settings) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("gravitee", settings));
            context.registerBean(PropertySourcesPlaceholderConfigurer.class);
            context.registerBean(Vertx.class, () -> vertx, definition -> definition.setDestroyMethodName(""));
            context.registerBean(Node.class, () ->
                (Node) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Node.class }, (proxy, method, args) ->
                    method.getName().equals("hashCode") ? 0 : null
                )
            );
            context.refresh();
            HttpFetcher fetcher = new HttpFetcher(configuration("http://docs.test/docs"));
            context.getAutowireCapableBeanFactory().autowireBean(fetcher);
            return fetcher;
        }
    }

    private HttpFetcher fetcher(String url, String... addresses) {
        return withClient(new HttpFetcher(configuration(url), host -> resolve(host, addresses)));
    }

    /** The servers of these tests can only listen on a loopback address. */
    private HttpFetcher acceptingLoopback(String url) {
        return new HttpFetcher(configuration(url), host -> resolve(host, "127.0.0.1")) {
            @Override
            boolean isPrivate(InetAddress address) {
                return false;
            }
        };
    }

    private InetAddress[] resolve(String host, String... addresses) throws UnknownHostException {
        resolvedHosts.add(host);
        InetAddress[] resolved = new InetAddress[addresses.length];
        for (int i = 0; i < addresses.length; i++) {
            resolved[i] = InetAddress.getByName(addresses[i]);
        }
        return resolved;
    }

    private HttpFetcher restricted(HttpFetcher fetcher) {
        ReflectionTestUtils.setField(fetcher, HttpFetcher.class, "allowFromPrivate", false, boolean.class);
        return withClient(fetcher);
    }

    private HttpFetcher withClient(HttpFetcher fetcher) {
        ReflectionTestUtils.setField(fetcher, HttpFetcher.class, "httpClientTimeout", 5_000, int.class);
        fetcher.setVertx(vertx);
        return fetcher;
    }

    private static HttpFetcher proxied(HttpFetcher fetcher, NetServer proxy) {
        ((HttpFetcherConfiguration) fetcher.getConfiguration()).setUseSystemProxy(true);
        ReflectionTestUtils.setField(fetcher, "httpClientProxyType", "HTTP");
        ReflectionTestUtils.setField(fetcher, "httpClientProxyHttpsHost", "localhost");
        ReflectionTestUtils.setField(fetcher, "httpClientProxyHttpsPort", proxy.actualPort());
        return fetcher;
    }

    private NetServer proxy(CompletableFuture<String> requestLine) throws Exception {
        return vertx
            .createNetServer()
            .connectHandler(socket ->
                socket.handler(buffer -> {
                    requestLine.complete(buffer.toString().lines().findFirst().orElse(""));
                    socket.close();
                })
            )
            .listen(0)
            .toCompletionStage()
            .toCompletableFuture()
            .get(10, TimeUnit.SECONDS);
    }

    private static HttpFetcherConfiguration configuration(String url) {
        HttpFetcherConfiguration configuration = new HttpFetcherConfiguration();
        configuration.setUrl(url);
        return configuration;
    }

    private static String contentOf(HttpFetcher fetcher) throws Exception {
        return new String(fetcher.fetch().getContent().readAllBytes());
    }
}
