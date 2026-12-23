## [3.0.3](https://github.com/gravitee-io/gravitee-fetcher-http/compare/3.0.2...3.0.3) (2026-12-23)


### Bug Fixes

* complete the private address ranges ([0053e44](https://github.com/gravitee-io/gravitee-fetcher-http/commit/0053e4499df8bd4b7a831dff9f439f9b1915967c))
* connect to the checked address and return a generic error ([c6ca718](https://github.com/gravitee-io/gravitee-fetcher-http/commit/c6ca7185daaa23586b13c26ab59d22e1150b77f5))

## [3.0.2](https://github.com/gravitee-io/gravitee-fetcher-http/compare/3.0.1...3.0.2) (2026-10-21)


### Bug Fixes

* hide the proxy password from the client cache key and test the key ([00738b4](https://github.com/gravitee-io/gravitee-fetcher-http/commit/00738b4c786377993b6615593446ff0863d3f7df))
* pick the HTTPS proxy and port for any case of the https scheme ([2f92a03](https://github.com/gravitee-io/gravitee-fetcher-http/commit/2f92a0348ba5b52303fbec3a7a58013c10ada47f))
* reset the request of a non-200 response to free its pooled connection ([eaf5254](https://github.com/gravitee-io/gravitee-fetcher-http/commit/eaf52549265520dd73b9ee9c50e20f6510a86af2))
* reuse one Vert.x HTTP client across fetches ([3538623](https://github.com/gravitee-io/gravitee-fetcher-http/commit/3538623a96ecce0456b58ec09d97a9d84f6617db))

## [3.0.1](https://github.com/gravitee-io/gravitee-fetcher-http/compare/3.0.0...3.0.1) (2026-07-10)


### Bug Fixes

* fail fetch when the connection stalls while reading the response ([a496aaa](https://github.com/gravitee-io/gravitee-fetcher-http/commit/a496aaabca4675b6ab082354fa94e57f2337fbc2))
* fail fetch with status details on non-200 responses ([ae1fae4](https://github.com/gravitee-io/gravitee-fetcher-http/commit/ae1fae47497816c0e4830b3efaa069d790768368))
* log fetch errors once and unwrap the async exception wrapper ([86c2001](https://github.com/gravitee-io/gravitee-fetcher-http/commit/86c2001b0333c1fd573e9d5ce26491cef295e377))
* propagate response stream errors when reading the fetched body ([3a01091](https://github.com/gravitee-io/gravitee-fetcher-http/commit/3a01091efce345822b94f11399acac29045e47d1))
* restore interrupt status when fetch is interrupted ([708f5ee](https://github.com/gravitee-io/gravitee-fetcher-http/commit/708f5eea81fe5045cb7623dad05f24a64269baea))

# [3.0.0](https://github.com/gravitee-io/gravitee-fetcher-http/compare/2.1.1...3.0.0) (2026-06-17)


### Bug Fixes

* upgrade gravitee orb ([a7b247d](https://github.com/gravitee-io/gravitee-fetcher-http/commit/a7b247d08a6834eabac2a5bcc4738ff303230766))


### Features

* upgrade to vertx 5 ([60e8285](https://github.com/gravitee-io/gravitee-fetcher-http/commit/60e8285296aa7a9d09d3e49906bd38597643e2b7))


### BREAKING CHANGES

* upgrade to vertx5

## [2.1.1](https://github.com/gravitee-io/gravitee-fetcher-http/compare/2.1.0...2.1.1) (2024-09-11)


### Bug Fixes

* improve schema form ([7375d28](https://github.com/gravitee-io/gravitee-fetcher-http/commit/7375d283f96b3299aa93d83904b2b8db6a5e6abc))

# [2.1.0](https://github.com/gravitee-io/gravitee-fetcher-http/compare/2.0.2...2.1.0) (2024-09-03)


### Features

* improve fetchCron field ([a1ea6f3](https://github.com/gravitee-io/gravitee-fetcher-http/commit/a1ea6f336c86df32c3f554387bf5a0406d3b89d4))

## [2.0.2](https://github.com/gravitee-io/gravitee-fetcher-http/compare/2.0.1...2.0.2) (2024-07-15)


### Bug Fixes

* remove html from schema ([7695e2a](https://github.com/gravitee-io/gravitee-fetcher-http/commit/7695e2a39e7d9e66b8cce814cc42f5f125be2a68))

## [2.0.1](https://github.com/gravitee-io/gravitee-fetcher-http/compare/2.0.0...2.0.1) (2024-06-10)


### Bug Fixes

* **deps:** update dependency org.wiremock:wiremock-standalone to v3.6.0 ([6f4ff19](https://github.com/gravitee-io/gravitee-fetcher-http/commit/6f4ff191db52a6497c1cd2b4401e35b7f49c7877))
* use right scope for lib ([d19aa3a](https://github.com/gravitee-io/gravitee-fetcher-http/commit/d19aa3a001b83f55f8ef9c7c11b810a30aeb3a84))

# [2.0.0](https://github.com/gravitee-io/gravitee-fetcher-http/compare/1.12.0...2.0.0) (2024-06-05)


### chore

* bump dependencies ([9d39e04](https://github.com/gravitee-io/gravitee-fetcher-http/commit/9d39e042527fceb56d1977878abca34ef829fdf4))


### BREAKING CHANGES

* require JDK 17
