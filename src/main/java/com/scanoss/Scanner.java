// SPDX-License-Identifier: MIT
/*
 * Copyright (c) 2023, SCANOSS
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package com.scanoss;

import com.scanoss.api.types.model.ComponentsLicenseResponse;
import com.scanoss.api.types.model.CopyrightEvidenceResponse;
import com.scanoss.api.types.model.ComponentLicenseInfo;
import com.scanoss.api.types.model.CopyrightEvidenceItem;
import com.scanoss.api.types.model.FileResult;
import com.scanoss.api.types.model.InfoCode;
import com.scanoss.api.types.model.LicenseEvidenceItem;
import com.scanoss.api.types.model.LicenseEvidenceResponse;
import com.scanoss.api.types.model.Request;
import com.scanoss.api.types.model.ScanEnvelope;
import com.scanoss.api.types.model.ScanResult;
import com.scanoss.dto.ScanFileResult;
import com.scanoss.exceptions.ScannerException;
import com.scanoss.exceptions.WinnowingException;
import com.scanoss.filters.FilterConfig;
import com.scanoss.filters.factories.FileFilterFactory;
import com.scanoss.filters.factories.FolderFilterFactory;
import com.scanoss.processor.*;
import com.scanoss.rest.ApiVersion;
import com.scanoss.rest.ScanApi;
import com.scanoss.rest.ScanApiV3;
import com.scanoss.settings.Bom;
import com.scanoss.settings.FileSnippet;
import com.scanoss.settings.ScanossSettings;
import com.scanoss.utils.JsonUtils;
import com.scanoss.v3.V3Results;
import com.scanoss.v3.V3Selector;
import lombok.*;
import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.io.IOException;
import java.net.Proxy;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static com.scanoss.ScanossConstants.*;

/**
 * SCANOSS Scanner Class
 * <p>
 * This class provides helpers to Fingerprint (WFP) or Scan a given folder or file.
 * </p>
 */
@Getter
@Builder
@Slf4j
public class Scanner {
    @Builder.Default
    private Boolean skipSnippets = Boolean.FALSE;  // Skip snippet generations

    @Builder.Default
    private Boolean allExtensions = Boolean.FALSE; // Fingerprint all file extensions

    @Builder.Default
    private Boolean obfuscate = Boolean.FALSE; // Obfuscate file path

    @Builder.Default
    private Boolean hpsm = Boolean.FALSE; // Enable High Precision Snippet Matching data collection

    @Builder.Default
    private Boolean hiddenFilesFolders = Boolean.FALSE; // Enable Scanning of hidden files/folders

    @Builder.Default
    private Boolean allFolders = Boolean.FALSE; // Enable Scanning of all folders (except hidden)

    @Builder.Default
    private Integer numThreads = DEFAULT_WORKER_THREADS;  // Number of parallel threads to use when processing a folder

    @Builder.Default
    private Duration timeout = Duration.ofSeconds(DEFAULT_TIMEOUT); // API POST timeout

    @Builder.Default
    private Integer retryLimit = DEFAULT_HTTP_RETRY_LIMIT; // Retry limit for posting scan requests

    private final String url;  // Alternative scanning URL
    private final String apiKey; // API key
    private final String scanFlags; // Scan flags to pass to the APIç
    private final String sbomType; // SBOM type (identify/ignore)
    private final String sbom;  // SBOM to supply while scanning
    private final int snippetLimit; // Size limit for a single line of generated snippet
    private final String customCert; // Custom certificate
    private final Proxy proxy; // Proxy
    private final Winnowing winnowing;
    private final ScanApi scanApi;
    private final ScanFileProcessor scanFileProcessor;
    private final WfpFileProcessor wfpFileProcessor;
    private final ScanossSettings settings;
    private final ScannerPostProcessor postProcessor;
    private final FilterConfig filterConfig;
    private Predicate<Path> fileFilter;
    private Predicate<Path> folderFilter;
    /**
     * Which scan API to use. {@link ApiVersion#AUTO} (default) picks v3 with an API key against the
     * hosted SCANOSS API (default URL or a {@code *.scanoss.com} host) and v2 otherwise (the free OSSKB,
     * self-hosted or custom servers, no key). Holds the resolved value ({@code V2} or {@code V3}) after
     * construction.
     */
    @Builder.Default
    private ApiVersion apiVersion = ApiVersion.AUTO;
    /**
     * v3 only: how many candidate components per match the server returns ({@code "5"}, {@code "all"}).
     * {@code null}: 5 when the BOM has include rules (so a declared component can be found among
     * the candidates), else the server default.
     */
    private final String maxComponents;
    /** Receives each distinct {@code SCANOSS-Notice} the server sends (null: it is logged as a warning). */
    private final Consumer<String> noticeHandler;
    private final ScanApiV3 scanApiV3;

    @SuppressWarnings("unused")
    private Scanner(Boolean skipSnippets, Boolean allExtensions, Boolean obfuscate, Boolean hpsm,
                    Boolean hiddenFilesFolders, Boolean allFolders, Integer numThreads, Duration timeout,
                    Integer retryLimit, String url, String apiKey, String scanFlags, String sbomType, String sbom,
                    Integer snippetLimit, String customCert, Proxy proxy,
                    Winnowing winnowing, ScanApi scanApi,
                    ScanFileProcessor scanFileProcessor, WfpFileProcessor wfpFileProcessor,
                    ScanossSettings settings,
                    ScannerPostProcessor postProcessor, FilterConfig filterConfig,
                    Predicate<Path> fileFilter,
                    Predicate<Path> folderFilter,
                    ApiVersion apiVersion, String maxComponents, Consumer<String> noticeHandler,
                    ScanApiV3 scanApiV3
    ) {
        this.skipSnippets = skipSnippets;
        this.allExtensions = allExtensions;
        this.obfuscate = obfuscate;
        this.hpsm = hpsm;
        this.hiddenFilesFolders = hiddenFilesFolders;
        this.allFolders = allFolders;
        this.numThreads = numThreads;
        this.timeout = timeout;
        this.retryLimit = retryLimit;
        this.url = url;
        this.apiKey = apiKey;
        this.scanFlags = scanFlags;
        this.sbomType = sbomType;
        this.sbom = sbom;
        this.snippetLimit = snippetLimit;
        this.customCert = customCert;
        this.proxy = proxy;
        this.settings = Objects.requireNonNullElseGet(settings, () -> ScanossSettings.builder().build());
        this.noticeHandler = noticeHandler;
        // AUTO looks at the same key the API clients will send: the configured one, else SCANOSS_API_KEY.
        this.apiVersion = Objects.requireNonNullElse(apiVersion, ApiVersion.AUTO).resolve(url,
                apiKey != null && !apiKey.isBlank() ? apiKey : System.getenv("SCANOSS_API_KEY"));
        boolean v3 = this.apiVersion == ApiVersion.V3;
        Bom bom = this.settings.getBom();
        this.maxComponents = maxComponents != null ? maxComponents
                : (bom != null && bom.getInclude() != null && !bom.getInclude().isEmpty() ? "5" : null);

        FileSnippet fileSnippetConfig = this.settings.getSettings().getFileSnippet();
        this.winnowing = Objects.requireNonNullElseGet(winnowing, () ->
                Winnowing.builder().skipSnippets(skipSnippets).allExtensions(allExtensions).obfuscate(obfuscate)
                        .hpsm(hpsm).snippetLimit(snippetLimit)
                        .skipHeaders(fileSnippetConfig != null && Boolean.TRUE.equals(fileSnippetConfig.getSkipHeaders()))
                        .skipHeadersLimit(fileSnippetConfig != null && fileSnippetConfig.getSkipHeadersLimit() != null ? fileSnippetConfig.getSkipHeadersLimit() : 0)
                        .fileHashType(v3 ? FileHashType.CRC64 : FileHashType.MD5) // v3 keys files by CRC64
                        .build());
        this.scanApi = Objects.requireNonNullElseGet(scanApi, () ->
                ScanApi.builder().url(url).apiKey(this.apiKey).timeout(timeout).retryLimit(retryLimit).flags(scanFlags)
                        .sbomType(sbomType).sbom(sbom).customCert(customCert).proxy(proxy).settings(this.settings)
                        .noticeHandler(noticeHandler)
                        .build());
        this.scanApiV3 = scanApiV3 != null || !v3 ? scanApiV3 :
                ScanApiV3.builder().baseUrl(v3BaseUrl(url)).apiKey(this.apiKey).timeout(timeout)
                        .retryLimit(retryLimit).customCert(customCert).proxy(proxy).settings(this.settings)
                        .maxComponents(this.maxComponents).workers(numThreads).noticeHandler(noticeHandler)
                        .build();
        this.scanFileProcessor = Objects.requireNonNullElseGet(scanFileProcessor, () ->
                ScanFileProcessor.builder().winnowing(this.winnowing).scanApi(this.scanApi).build());
        this.wfpFileProcessor = Objects.requireNonNullElseGet(wfpFileProcessor, () -> WfpFileProcessor.builder()
                .winnowing(this.winnowing)
                .build());
        this.postProcessor = Objects.requireNonNullElseGet(postProcessor, () ->
                ScannerPostProcessor.builder().build());

        this.filterConfig = Objects.requireNonNullElseGet(filterConfig, () -> FilterConfig.builder()
                .allFolders(allFolders)
                .allExtensions(allExtensions)
                .hiddenFilesFolders(hiddenFilesFolders)
                .gitIgnorePatterns(this.settings.getScanningIgnorePattern())
                .build());

        this.fileFilter = Objects.requireNonNullElseGet(fileFilter , () -> FileFilterFactory.build(this.filterConfig));
        this.folderFilter = Objects.requireNonNullElseGet(folderFilter, () -> FolderFilterFactory.build(this.filterConfig));
    }

    /**
     * Generate a WFP/Fingerprint for the given file
     *
     * @param filename file to fingerprint
     * @return WFP
     * @throws ScannerException   Something in Scanning failed
     * @throws WinnowingException Something in Winnowing failed
     */
    public String wfpFile(@NonNull String filename) throws ScannerException, WinnowingException {
        if (filename.isEmpty()) {
            throw new ScannerException("No filename specified. Cannot fingerprint");
        }
        File file = new File(filename);
        if (!file.exists() || !file.isFile()) {
            throw new ScannerException(String.format("File does not exist or is not a file: %s", filename));
        }
        return this.winnowing.wfpForFile(filename, filename);
    }

    /**
     * Strip the leading string from the specified path
     *
     * @param scanDir Root path
     * @param path    Path to strip
     * @return Updated (if necessary) path
     */
    private String stripDirectory(String scanDir, String path) {
        int length = scanDir.endsWith(File.separator) ? scanDir.length() : scanDir.length() + 1;
        if (length > 0 && path.startsWith(scanDir)) {
            return path.substring(length);
        }
        return path;
    }

    /**
     * Generate Search the specified folder and pass to the given processor
     *
     * @param folder    folder/directory to fingerprint
     * @param processor processor to take action on the filtered file
     * @return List of results
     * @throws ScannerException   Something in Scanning failed
     * @throws WinnowingException Something in Winnowing failed
     */
    public List<String> processFolder(@NonNull String folder, FileProcessor processor) throws ScannerException, WinnowingException {
        if (processor == null) {
            throw new ScannerException("No file processor object specified.");
        }
        if (folder.isEmpty()) {
            throw new ScannerException("No folder/directory specified. Cannot process request.");
        }
        File dir = new File(folder);
        if (!dir.exists() || !dir.isDirectory()) {
            throw new ScannerException(String.format("Folder/directory does not exist or is not a folder: %s", folder));
        }
        ExecutorService executorService = Executors.newFixedThreadPool(numThreads);
        List<Future<String>> futures = new ArrayList<>();
        try {
            Files.walkFileTree(Paths.get(folder), new SimpleFileVisitor<>() {
                @NonNull
                @Override
                public FileVisitResult preVisitDirectory(Path file, @NonNull BasicFileAttributes attrs) {
                    if(folderFilter.test(file)) {
                        log.debug("Processing file: {}", file.getFileName().toString());
                        return FileVisitResult.SKIP_SUBTREE; // Skip the rest of this directory tree
                    }
                    return FileVisitResult.CONTINUE;
                }

                @NonNull
                @Override
                public FileVisitResult visitFile(Path file, @NonNull BasicFileAttributes attrs) {
                    if (attrs.isRegularFile() && !fileFilter.test(file) && attrs.size() > 0) {
                        String filename = file.toString();
                        Future<String> future = executorService.submit(() -> processor.process(filename, stripDirectory(folder, filename)));
                        futures.add(future);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (SecurityException | InvalidPathException | IOException e) {
            throw new ScannerException(String.format("Problem encountered processing folder %s", folder), e);
        } finally {
            executorService.shutdown();
        }
        log.debug("Found {} files to process.", futures.size());
        return processFutures(futures);
    }


    /**
     * Process the given list of files (including paths)
     * <p>
     *     This method still applies the file/folder filtering to remove unwanted files from the scan list.
     *     Configure the Scanner object to skip these filters before calling this method if desired.
     * </p>
     * @param root root folder for the files
     * @param files list of files
     * @param processor processor to take action on the filtered file
     * @return List of results
     * @throws ScannerException   Something in Scanning failed
     * @throws WinnowingException Something in Winnowing failed
     */
    public List<String> processFileList(@NonNull String root, @NonNull List<String> files, FileProcessor processor) throws ScannerException, WinnowingException {
        if (processor == null) {
            throw new ScannerException("No file processor object specified.");
        }
        File rootDir = new File(root);
        if (!rootDir.exists() || !rootDir.isDirectory()) {
            throw new ScannerException(String.format("Folder/directory does not exist or is not a folder: %s", root));
        }
        if (files.isEmpty()) {
            throw new ScannerException("No file list specified. Cannot process request.");
        }
        ExecutorService executorService = Executors.newFixedThreadPool(numThreads);
        List<Future<String>> futures = new ArrayList<>();
        try {
            for(String file : files) {
                Path path = Path.of(file);
                boolean skipDir = false;
                for (Path p : path) {
                    // should we skip this folder or not
                    if (this.folderFilter.test(p)) {  // should we skip this folder or not
                        skipDir = true;
                        break;
                    }
                }
                if (skipDir) {
                    continue; // skip this file as the folder is not allowed
                }

                if (!this.fileFilter.test(path)) {
                    Path fullPath = Path.of(root, file);
                    File f = fullPath.toFile();
                    if (f.exists() && f.isFile() && f.length() > 0 && ! Files.isSymbolicLink(fullPath)) {
                        String filename = f.toString();
                        log.debug("Adding file to processing list: {} - {}", file, filename);
                        Future<String> future = executorService.submit(() -> processor.process(filename, stripDirectory(root, filename)));
                        futures.add(future);
                    }
                }
            }
        } catch (SecurityException | InvalidPathException e) {
            throw new ScannerException(String.format("Problem encountered processing folder %s", root), e);
        } finally {
            executorService.shutdown();
        }
        log.debug("Found {} list files to process.", futures.size());
        return processFutures(futures);
    }

    private List<String> processFutures(@NonNull List<Future<String>> futures) throws ScannerException {
        List<String> results = new ArrayList<>(futures.size());
        for (Future<String> future : futures) {
            try {
                String result = future.get();
                if (result != null && !result.isEmpty()) {
                    results.add(result);
                } else {
                    log.warn("something went wrong processing result: {}", future);
                }
            } catch (InterruptedException | ExecutionException e) {
                if (log.isDebugEnabled()) {
                    log.error("Issue encountered processing subtask futures: {}", e.getLocalizedMessage(), e);
                }
                throw new ScannerException("File processing subtask failed", e);
            }
        }
        return results;
    }

    /**
     * Generate WFPs/Fingerprints for the given folder
     *
     * @param folder folder/directory to fingerprint
     * @return List of WFPs
     * @throws ScannerException   Something in Scanning failed
     * @throws WinnowingException Something in Winnowing failed
     */
    public List<String> wfpFolder(@NonNull String folder) throws ScannerException, WinnowingException {
        return processFolder(folder, wfpFileProcessor);
    }

    /**
     * Scan the given file
     *
     * @param filename file to scan
     * @return scan results string (in JSON format)
     * @throws ScannerException     Something in Scanning failed
     * @throws WinnowingException   Something in Winnowing failed
     */
    public String scanFile(@NonNull String filename) throws ScannerException, WinnowingException {
        String wfp = wfpFile(filename);
        if (wfp == null || wfp.isEmpty()) {
            return "";
        }

        if (apiVersion == ApiVersion.V3) {
            return scanV3(List.of(wfp)).stream().findFirst().orElse("");
        }
        String result = scanApi.scan(wfp, "", 1);
        return postProcessResult(result);
    }

    /**
     * Scan the given folder
     *
     * @param folder folder to scan
     * @return List of scan result strings (in JSON format)
     */
    public List<String> scanFolder(@NonNull String folder) {
        if (apiVersion == ApiVersion.V3) {
            return scanV3(processFolder(folder, wfpFileProcessor));
        }
        List<String> results = processFolder(folder, scanFileProcessor);
        return postProcessResults(results);
    }

    /**
     * Scan the given list of files
     *
     * @param folder root folder
     * @param files list of files to scan
     * @return List of scan result strings (in JSON format)
     */
    public List<String> scanFileList(@NonNull String folder, @NonNull List<String> files) {
        if (apiVersion == ApiVersion.V3) {
            return scanV3(processFileList(folder, files, wfpFileProcessor));
        }
        List<String> results = processFileList(folder, files, scanFileProcessor);
        return postProcessResults(results);
    }


    /**
     * Processes the result string and provides a post-processed output.
     *
     * @param rawResults the raw result string to be processed.
     * @return the post-processed result string.
     */
    private String postProcessResult(String rawResults) {
        if (rawResults == null || rawResults.isEmpty()) {
            return "";
        }
        return postProcessResults(List.of(rawResults)).stream()
                .findFirst()
                .orElse("");
    }

    /**
     * Processes the given list of raw scan results by applying deobfuscation and post-processing steps based on settings.
     *
     * @param rawResults a list of raw scan results in string format to be processed
     * @return a list of processed scan results in string format
     */
    private List<String> postProcessResults(List<String> rawResults) {
        List<ScanFileResult> scanFileResults = JsonUtils.toScanFileResults(rawResults);

        if (obfuscate) {
            scanFileResults = deobfuscateResults(scanFileResults);
        }

        Bom bom = settings.getBom();
        if (bom != null) {
            scanFileResults = this.postProcessor.process(scanFileResults, bom);
        }

        return JsonUtils.toRawJsonString(scanFileResults);
    }

    /**
     * v3: scan the fingerprints of every file as one scan session, then turn the result into the
     * same per-file JSON the v2 API returns. BOM {@code include}/{@code ignore} rules and the ranking
     * threshold are applied here, as the v2 engine would have (identified matches get
     * {@code "status": "identified"}); licenses and copyrights are looked up for the matched
     * components; then {@code remove}/{@code replace} run as for v2.
     *
     * @param wfps fingerprints, one entry per file
     * @return scan result strings (JSON, one per file)
     */
    private List<String> scanV3(List<String> wfps) {
        String wfp = String.join("", wfps);
        if (wfp.isBlank()) {
            return new ArrayList<>();
        }
        ScanEnvelope envelope = scanApiV3.scan(wfp);
        ScanResult result = envelope.getResult();
        if (result == null) {
            throw new ScannerException(String.format("Scan %s completed without a result", envelope.getScanId()));
        }
        Bom bom = settings.getBom();
        rescanUnclaimed(result, wfps, bom);
        if (obfuscate && result.getFiles() != null) {
            for (FileResult file : result.getFiles()) {
                file.setPath(winnowing.deobfuscateFilePath(file.getPath()));
            }
        }
        Set<String> identified = V3Selector.apply(result, bom, rankingThreshold());
        V3Results.Decoration decoration = decorate(V3Results.lookupRequests(result));
        List<ScanFileResult> scanFileResults = V3Results.toScanFileResults(result, identified, decoration);
        if (bom != null) {
            scanFileResults = this.postProcessor.process(scanFileResults, bom);
        }
        return JsonUtils.toRawJsonString(scanFileResults);
    }

    /**
     * Look up declared licenses, file license evidence and copyright evidence for the matched
     * components. A failed lookup leaves that part out (logged) instead of failing the scan.
     */
    private V3Results.Decoration decorate(List<Request> requests) {
        if (requests.isEmpty()) {
            return V3Results.Decoration.of(null, null, null);
        }
        ComponentsLicenseResponse licenses = null;
        LicenseEvidenceResponse licenseEvidence = null;
        CopyrightEvidenceResponse copyrightEvidence = null;
        try {
            licenses = withoutVersionFallback(requests, scanApiV3::licenses, ComponentsLicenseResponse::getComponents,
                    i -> VERSION_NOT_FOUND.equals(i.getInfoCode()), ComponentLicenseInfo::getPurl,
                    ComponentLicenseInfo::getRequirement, ComponentLicenseInfo::setRequirement);
        } catch (RuntimeException e) {
            log.warn("License lookup failed; declared licenses are left out: {}", e.getMessage());
        }
        try {
            licenseEvidence = withoutVersionFallback(requests, scanApiV3::licenseEvidence,
                    LicenseEvidenceResponse::getComponents, i -> i.getInfoCode() == InfoCode.VERSION_NOT_FOUND,
                    LicenseEvidenceItem::getPurl, LicenseEvidenceItem::getRequirement, LicenseEvidenceItem::setRequirement);
        } catch (RuntimeException e) {
            log.warn("License evidence lookup failed; file licenses are left out: {}", e.getMessage());
        }
        try {
            copyrightEvidence = withoutVersionFallback(requests, scanApiV3::copyrightEvidence,
                    CopyrightEvidenceResponse::getComponents, i -> i.getInfoCode() == InfoCode.VERSION_NOT_FOUND,
                    CopyrightEvidenceItem::getPurl, CopyrightEvidenceItem::getRequirement, CopyrightEvidenceItem::setRequirement);
        } catch (RuntimeException e) {
            log.warn("Copyright evidence lookup failed; copyrights are left out: {}", e.getMessage());
        }
        return V3Results.Decoration.of(licenses, licenseEvidence, copyrightEvidence);
    }

    private static final String VERSION_NOT_FOUND = "VERSION_NOT_FOUND";
    private static final String ALL_COMPONENTS = "all";

    /**
     * Run a lookup, then ask again without a version for the components whose version the
     * server does not know (a match's version is the tag it was mined from, e.g.
     * {@code mysql-8.4.3}, which the lookup services may not resolve). The answers of the second
     * request replace the not-found items, re-labelled with the version first asked for so they
     * attach to the match.
     */
    private <R, I> R withoutVersionFallback(List<Request> requests, Function<List<Request>, R> lookup,
                                            Function<R, List<I>> items, java.util.function.Predicate<I> notFound,
                                            Function<I, String> purl, Function<I, String> requirement,
                                            BiConsumer<I, String> setRequirement) {
        R first = lookup.apply(requests);
        List<I> firstItems = first == null ? null : items.apply(first);
        if (firstItems == null) {
            return first;
        }
        Map<String, String> askedFor = new HashMap<>(); // purl -> requirement asked for
        List<Request> retry = new ArrayList<>();
        for (I item : firstItems) {
            String p = purl.apply(item);
            String req = requirement.apply(item);
            if (notFound.test(item) && p != null && req != null && !req.isEmpty() && askedFor.putIfAbsent(p, req) == null) {
                retry.add(new Request().purl(p));
            }
        }
        if (retry.isEmpty()) {
            return first;
        }
        R second;
        try {
            second = lookup.apply(retry);
        } catch (RuntimeException e) {
            log.debug("Version-less lookup retry failed: {}", e.getMessage());
            return first;
        }
        List<I> secondItems = second == null ? null : items.apply(second);
        if (secondItems == null) {
            return first;
        }
        firstItems.removeIf(i -> notFound.test(i) && askedFor.containsKey(purl.apply(i)));
        for (I item : secondItems) {
            String asked = askedFor.get(purl.apply(item));
            if (asked != null) {
                setRequirement.accept(item, asked);
                firstItems.add(item);
            }
        }
        return first;
    }

    /**
     * Second pass for include rules: the server returns at most {@code max_components} candidates
     * per file and may leave the declared component out of them. Files an include rule applies
     * to but whose candidates miss its component are scanned again with every candidate
     * ({@code max_components=all}) and replace their first-pass entries. Only those files: every
     * candidate of a popular file can run into the thousands.
     */
    private void rescanUnclaimed(ScanResult result, List<String> wfps, Bom bom) {
        if (ALL_COMPONENTS.equalsIgnoreCase(maxComponents)) {
            return;
        }
        List<String> paths = V3Selector.unclaimed(result, bom);
        if (paths.isEmpty()) {
            return;
        }
        Map<String, String> wfpByPath = new HashMap<>();
        for (String wfp : wfps) {
            String path = wfpPath(wfp);
            if (path != null) {
                wfpByPath.put(path, wfp);
            }
        }
        StringBuilder again = new StringBuilder();
        for (String path : paths) {
            String wfp = wfpByPath.get(path);
            if (wfp != null) {
                again.append(wfp);
            }
        }
        if (again.length() == 0) {
            return;
        }
        log.debug("Rescanning {} file(s) with every candidate for their include rules", paths.size());
        ScanResult second;
        try {
            second = scanApiV3.scan(again.toString(), ALL_COMPONENTS).getResult();
        } catch (RuntimeException e) {
            log.warn("Rescan for include rules failed; keeping the first-pass candidates: {}", e.getMessage());
            return;
        }
        if (second == null || second.getFiles() == null) {
            return;
        }
        Map<String, FileResult> byPath = new HashMap<>();
        second.getFiles().forEach(f -> byPath.putIfAbsent(f.getPath(), f));
        List<FileResult> files = result.getFiles();
        for (int i = 0; i < files.size(); i++) {
            FileResult replacement = byPath.get(files.get(i).getPath());
            if (replacement != null) {
                files.set(i, replacement);
            }
        }
        if (second.getComponents() != null) {
            if (result.getComponents() == null) {
                result.setComponents(new HashMap<>());
            }
            second.getComponents().forEach(result.getComponents()::putIfAbsent);
        }
    }

    /** The path of a single-file WFP ({@code file=<key>,<size>,<path>}), or {@code null}. */
    static String wfpPath(String wfp) {
        if (wfp == null || !wfp.startsWith("file=")) {
            return null;
        }
        int eol = wfp.indexOf('\n');
        String[] parts = wfp.substring(5, eol < 0 ? wfp.length() : eol).split(",", 3);
        return parts.length == 3 ? parts[2] : null;
    }

    /** The settings' ranking threshold, or 0 (off) when unset or ranking is disabled. */
    private int rankingThreshold() {
        FileSnippet fs = settings.getSettings() == null ? null : settings.getSettings().getFileSnippet();
        if (fs == null || !fs.isRankingThresholdSet() || Boolean.FALSE.equals(fs.getRankingEnabled())) {
            return 0;
        }
        return fs.getRankingThreshold();
    }

    /**
     * The v3 base URL for a configured scan URL: {@code https://host[/prefix]/scan/direct} becomes
     * {@code https://host[/prefix]}; {@code null} gives the default ({@code https://api.scanoss.com}).
     */
    static String v3BaseUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String base = url.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.endsWith("/" + "scan/direct")) {
            base = base.substring(0, base.length() - "/scan/direct".length());
        }
        return base;
    }

    /**
     * Deobfuscate the file paths in a list of ScanFileResult.
     *
     * @param scanFileResults List of ScanFileResult to be deobfuscated
     * @return List of ScanFileResult with deobfuscated file paths
     */
    private List<ScanFileResult> deobfuscateResults(@NonNull List<ScanFileResult> scanFileResults) {
        return scanFileResults.stream()
                .map(result -> result.withFilePath(winnowing.deobfuscateFilePath(result.getFilePath())))
                .collect(Collectors.toList());
    }
}