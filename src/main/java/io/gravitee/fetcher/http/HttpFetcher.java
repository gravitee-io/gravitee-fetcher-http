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

import io.gravitee.common.http.HttpHeaders;
import io.gravitee.common.http.HttpStatusCode;
import io.gravitee.common.utils.UUID;
import io.gravitee.fetcher.api.Fetcher;
import io.gravitee.fetcher.api.FetcherConfiguration;
import io.gravitee.fetcher.api.FetcherException;
import io.gravitee.fetcher.api.Resource;
import io.gravitee.node.api.Node;
import io.gravitee.node.api.utils.NodeUtils;
import io.vertx.core.Handler;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.*;
import io.vertx.core.net.ProxyOptions;
import io.vertx.core.net.ProxyType;
import io.vertx.core.net.SocketAddress;
import java.io.ByteArrayInputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.support.CronExpression;

/**
 * @author David BRASSELY (david.brassely at graviteesource.com)
 * @author Nicolas GERAUD (nicolas.geraud at graviteesource.com)
 * @author GraviteeSource Team
 */
public class HttpFetcher implements Fetcher {

    private static final Logger logger = LoggerFactory.getLogger(HttpFetcher.class);

    private static final String HTTPS_SCHEME = "https";

    /** The only failure message the caller gets: what the remote server answered, or why it failed, goes to the log. */
    private static final String UNABLE_TO_FETCH = "Unable to fetch Http content";

    /** 64:ff9b::/96, in hexadecimal */
    private static final String NAT64_PREFIX = "0064ff9b0000000000000000";

    /** ::/96, in hexadecimal */
    private static final String IPV4_COMPATIBLE_PREFIX = "000000000000000000000000";

    /** 2002::/16 (6to4), in hexadecimal */
    private static final String IPV6_TO_IPV4_PREFIX = "2002";

    private final HttpFetcherConfiguration httpFetcherConfiguration;

    private final HostResolver hostResolver;

    /** Same settings as the Management API's own check, which ignores allow-from-private once a whitelist is set. */
    @Value("${imports.allow-from-private:true}")
    private boolean allowFromPrivate = true;

    @Value("${imports.whitelist[0]:#{null}}")
    private String firstWhitelistedUrl;

    @Value("${httpClient.timeout:10000}")
    private int httpClientTimeout;

    @Value("${httpClient.proxy.type:HTTP}")
    private String httpClientProxyType;

    @Value("${httpClient.proxy.http.host:#{systemProperties['http.proxyHost'] ?: 'localhost'}}")
    private String httpClientProxyHttpHost;

    @Value("${httpClient.proxy.http.port:#{systemProperties['http.proxyPort'] ?: 3128}}")
    private int httpClientProxyHttpPort;

    @Value("${httpClient.proxy.http.username:#{null}}")
    private String httpClientProxyHttpUsername;

    @Value("${httpClient.proxy.http.password:#{null}}")
    private String httpClientProxyHttpPassword;

    @Value("${httpClient.proxy.https.host:#{systemProperties['https.proxyHost'] ?: 'localhost'}}")
    private String httpClientProxyHttpsHost;

    @Value("${httpClient.proxy.https.port:#{systemProperties['https.proxyPort'] ?: 3128}}")
    private int httpClientProxyHttpsPort;

    @Value("${httpClient.proxy.https.username:#{null}}")
    private String httpClientProxyHttpsUsername;

    @Value("${httpClient.proxy.https.password:#{null}}")
    private String httpClientProxyHttpsPassword;

    @Autowired
    private Vertx vertx;

    @Autowired
    private Node node;

    public HttpFetcher(HttpFetcherConfiguration httpFetcherConfiguration) {
        this(httpFetcherConfiguration, InetAddress::getAllByName);
    }

    HttpFetcher(HttpFetcherConfiguration httpFetcherConfiguration, HostResolver hostResolver) {
        this.httpFetcherConfiguration = httpFetcherConfiguration;
        this.hostResolver = hostResolver;
    }

    @Override
    public Resource fetch() throws FetcherException {
        if (
            httpFetcherConfiguration.isAutoFetch() &&
            (httpFetcherConfiguration.getFetchCron() == null || httpFetcherConfiguration.getFetchCron().isEmpty())
        ) {
            throw new FetcherException("Some required configuration attributes are missing.", null);
        }

        if (httpFetcherConfiguration.isAutoFetch() && httpFetcherConfiguration.getFetchCron() != null) {
            try {
                CronExpression.parse(httpFetcherConfiguration.getFetchCron());
            } catch (IllegalArgumentException e) {
                throw new FetcherException("Cron expression is invalid", e);
            }
        }

        try {
            Buffer buffer = fetchContent().get();
            if (buffer == null) {
                throw new FetcherException("The response has no content", null);
            }
            final Resource resource = new Resource();
            resource.setContent(new ByteArrayInputStream(buffer.getBytes()));
            return resource;
        } catch (Exception ex) {
            Throwable cause = ex instanceof ExecutionException && ex.getCause() != null ? ex.getCause() : ex;
            logger.error("Unable to fetch Http content from '{}'", httpFetcherConfiguration.getUrl(), cause);
            throw new FetcherException(UNABLE_TO_FETCH, cause);
        }
    }

    @Override
    public FetcherConfiguration getConfiguration() {
        return httpFetcherConfiguration;
    }

    private CompletableFuture<Buffer> fetchContent() throws FetcherException, UnknownHostException {
        Promise<Buffer> promise = Promise.promise();

        URI requestUri = URI.create(httpFetcherConfiguration.getUrl());
        if (requestUri.getHost() == null) {
            // A name with an underscore for example, which java.net.URI does not parse: the client needs a host.
            throw new FetcherException("The URL has no valid host", null);
        }
        InetAddress checkedAddress = checkedAddress(requestUri.getHost());
        boolean ssl = HTTPS_SCHEME.equalsIgnoreCase(requestUri.getScheme());

        final HttpClientOptions options = new HttpClientOptions()
            .setSsl(ssl)
            .setTrustAll(true)
            .setMaxPoolSize(1)
            .setKeepAlive(false)
            .setTcpKeepAlive(false)
            .setConnectTimeout(httpClientTimeout);

        if (httpFetcherConfiguration.isUseSystemProxy()) {
            ProxyOptions proxyOptions = new ProxyOptions();
            proxyOptions.setType(ProxyType.valueOf(httpClientProxyType));
            if (HTTPS_SCHEME.equals(requestUri.getScheme())) {
                proxyOptions.setHost(httpClientProxyHttpsHost);
                proxyOptions.setPort(httpClientProxyHttpsPort);
                proxyOptions.setUsername(httpClientProxyHttpsUsername);
                proxyOptions.setPassword(httpClientProxyHttpsPassword);
            } else {
                proxyOptions.setHost(httpClientProxyHttpHost);
                proxyOptions.setPort(httpClientProxyHttpPort);
                proxyOptions.setUsername(httpClientProxyHttpUsername);
                proxyOptions.setPassword(httpClientProxyHttpPassword);
            }
            options.setProxyOptions(proxyOptions);
        }

        final HttpClient httpClient = vertx.createHttpClient(options);

        final int port = requestUri.getPort() != -1 ? requestUri.getPort() : (HTTPS_SCHEME.equals(requestUri.getScheme()) ? 443 : 80);

        try {
            String relativeUri = (requestUri.getRawQuery() == null)
                ? requestUri.getRawPath()
                : requestUri.getRawPath() + '?' + requestUri.getRawQuery();

            final RequestOptions reqOptions = new RequestOptions()
                .setMethod(HttpMethod.GET)
                .setPort(port)
                .setHost(requestUri.getHost())
                .setURI(relativeUri)
                .putHeader(HttpHeaders.USER_AGENT, NodeUtils.userAgent(node))
                .putHeader("X-Gravitee-Request-Id", UUID.toString(UUID.random()))
                .setTimeout(httpClientTimeout);

            if (checkedAddress != null && !httpFetcherConfiguration.isUseSystemProxy()) {
                // Connect to the address that was checked: resolving the name again could give another one. The host of
                // the request stays the name, for the Host header and TLS. A proxy resolves the name itself.
                reqOptions.setServer(SocketAddress.inetSocketAddress(port, checkedAddress.getHostAddress()));
            }

            httpClient
                .request(reqOptions)
                .onFailure(
                    new Handler<Throwable>() {
                        @Override
                        public void handle(Throwable throwable) {
                            promise.fail(throwable);

                            // Close client
                            httpClient.close();
                        }
                    }
                )
                .onSuccess(
                    new Handler<HttpClientRequest>() {
                        @Override
                        public void handle(HttpClientRequest request) {
                            request.response(asyncResponse -> {
                                if (asyncResponse.failed()) {
                                    promise.fail(asyncResponse.cause());

                                    // Close client
                                    httpClient.close();
                                } else {
                                    HttpClientResponse response = asyncResponse.result();
                                    if (response.statusCode() == HttpStatusCode.OK_200) {
                                        response.bodyHandler(buffer -> {
                                            promise.complete(buffer);

                                            // Close client
                                            httpClient.close();
                                        });
                                    } else {
                                        promise.fail(
                                            new FetcherException(
                                                "Status code: " + response.statusCode() + ". Message: " + response.statusMessage(),
                                                null
                                            )
                                        );

                                        // Close client
                                        httpClient.close();
                                    }
                                }
                            });

                            request.exceptionHandler(throwable -> {
                                try {
                                    promise.fail(throwable);

                                    // Close client
                                    httpClient.close();
                                } catch (IllegalStateException ise) {
                                    // Do not take care about exception when closing client
                                }
                            });

                            request.end();
                        }
                    }
                );
        } catch (Exception ex) {
            logger.error("Unable to fetch content using HTTP", ex);
            promise.fail(ex);

            // Close client
            httpClient.close();
        }

        return promise.future().toCompletionStage().toCompletableFuture();
    }

    /**
     * Resolves and checks the host on every fetch, scheduled ones included. Every address of the name is checked, as the
     * Management API does.
     *
     * @return the address to connect to, or null when the settings do not restrict addresses: the host is then not
     * looked up here, as a node behind a proxy may be unable to.
     */
    private InetAddress checkedAddress(String host) throws FetcherException, UnknownHostException {
        if (allowFromPrivate || firstWhitelistedUrl != null) {
            return null;
        }
        InetAddress[] addresses = hostResolver.resolve(host);
        for (InetAddress address : addresses) {
            if (isPrivate(address)) {
                throw new FetcherException("The host resolves to a private address: " + address.getHostAddress(), null);
            }
        }
        return addresses[0];
    }

    // Overridden in tests, which can only listen on a loopback address
    boolean isPrivate(InetAddress address) throws UnknownHostException {
        if (
            address.isAnyLocalAddress() ||
            address.isLoopbackAddress() ||
            address.isLinkLocalAddress() ||
            address.isSiteLocalAddress() ||
            address.isMulticastAddress()
        ) {
            return true;
        }
        // The ranges InetAddress has no method for
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            // 0.0.0.0/8 (this network) and 100.64.0.0/10 (shared address space)
            return bytes[0] == 0 || (bytes[0] == 100 && (bytes[1] & 0xc0) == 64);
        }
        // fc00::/7 (unique local addresses)
        if ((bytes[0] & 0xfe) == 0xfc) {
            return true;
        }
        InetAddress embeddedAddress = embeddedIpv4Address(bytes);
        return embeddedAddress != null && isPrivate(embeddedAddress);
    }

    /** @return the IPv4 address an IPv6 address stands for, or null. Java itself only converts ::ffff:a.b.c.d. */
    private static InetAddress embeddedIpv4Address(byte[] ipv6) throws UnknownHostException {
        String prefix = HexFormat.of().formatHex(ipv6, 0, 12);
        if (prefix.equals(NAT64_PREFIX) || prefix.equals(IPV4_COMPATIBLE_PREFIX)) {
            return InetAddress.getByAddress(Arrays.copyOfRange(ipv6, 12, 16));
        }
        if (prefix.startsWith(IPV6_TO_IPV4_PREFIX)) {
            return InetAddress.getByAddress(Arrays.copyOfRange(ipv6, 2, 6));
        }
        return null;
    }

    public void setVertx(Vertx vertx) {
        this.vertx = vertx;
    }

    @FunctionalInterface
    interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }
}
