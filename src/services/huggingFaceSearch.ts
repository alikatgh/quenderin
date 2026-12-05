/**
 * Pure Hugging Face Hub discovery logic, ported from
 * apple/QuenderinKit/Sources/QuenderinKit/HuggingFaceModelSearch.swift.
 *
 * This module deliberately has no download, persistence or hardware side effects: it parses
 * Hub responses, resolves GGUF files, and builds the URLs/validation used by the desktop
 * routes. The network lives behind an injectable fetch so it is unit-testable without a call.
 */

/** A model repo that matched a search. */
export interface HFModelHit {
    /** "bartowski/Meta-Llama-3.1-8B-Instruct-GGUF" */
    id: string;
    downloads: number;
    /** An official gated repo (Meta/Google) needs HF license acceptance. */
    gated: boolean;
    likes: number;
    /** Hub tags (e.g. "text-generation", "gguf", "conversational"). */
    tags: string[];
    pipelineTag: string | null;
}

/** One downloadable GGUF quantization inside a repo. */
export interface HFQuant {
    repo: string;
    filename: string;
    sizeBytes: number;
    /** HF LFS oid — keeps the download verifiable, like the pinned catalog. */
    sha256: string | null;
}

export interface HuggingFaceFetchResponse {
    ok: boolean;
    status: number;
    json(): Promise<unknown>;
}

/** The network seam: a live `fetch` in production, a canned one in tests. */
export type HuggingFaceFetch = (url: string) => Promise<HuggingFaceFetchResponse>;

export interface HuggingFaceClient {
    search(query: string): Promise<HFModelHit[]>;
    quants(repo: string): Promise<HFQuant[]>;
}

export class HuggingFaceRequestError extends Error {
    constructor(message: string, readonly status?: number) {
        super(message);
        this.name = 'HuggingFaceRequestError';
    }
}

const SEARCH_BASE = 'https://huggingface.co/api/models';
const HUB_BASE = 'https://huggingface.co';

/**
 * HF returns `gated` as `false`, `"auto"`, or `"manual"`. Anything truthy/non-empty means
 * gated (the Swift helper treats every non-empty string other than "false" as gated).
 */
export function isGated(value: unknown): boolean {
    if (typeof value === 'boolean') return value;
    if (typeof value === 'string') return value.length > 0 && value.toLowerCase() !== 'false';
    return false;
}

/** Parse the quant tag (Q4_K_M, IQ3_XS, Q8_0…) from a GGUF filename; "GGUF" if none. */
export function quantLabel(filename: string): string {
    const match = filename.match(/(IQ|Q)\d+(_[A-Z0-9]+)*/i);
    return match ? match[0].toUpperCase() : 'GGUF';
}

interface MoEShape {
    totalParamsB: number;
    activeParamsB: number;
}

/** Detect the released GGUF MoE convention: `…-<total>B-A<active>B…`. */
function detectMoE(name: string): MoEShape | null {
    const match = name.match(/(\d+(?:\.\d+)?)b-a(\d+(?:\.\d+)?)b\b/);
    if (!match) return null;
    const total = Number(match[1]);
    const active = Number(match[2]);
    if (!Number.isFinite(total) || !Number.isFinite(active) || active <= 0 || active >= total) return null;
    return { totalParamsB: total, activeParamsB: active };
}

/** Last `(\d+(\.\d+)?)b` token — "Llama-3.2-1B" → 1, not 3.2. */
function paramsFromExplicitBToken(lower: string): number | null {
    const matches = [...lower.matchAll(/(\d+(?:\.\d+)?)\s*b\b/g)];
    if (matches.length === 0) return null;
    const value = Number(matches[matches.length - 1][1]);
    return Number.isFinite(value) ? value : null;
}

/** HF GGUF re-uploads often omit the param count, so map well-known codenames. */
function paramsFromKnownAlias(lower: string): number | null {
    const aliases: ReadonlyArray<readonly [string, number]> = [
        // Mistral
        ['mistral-large', 123],
        ['mistral-small', 22],
        ['mistral-nemo', 12],
        ['mistral-7b', 7],
        ['mixtral-8x22b', 141],
        ['mixtral-8x7b', 47],
        ['mixtral', 47],
        // Phi
        ['phi-4', 14],
        ['phi-3.5-mini', 3.8],
        ['phi-3-mini', 3.8],
        ['phi-3-medium', 14],
        ['phi-3-small', 7],
        ['phi-2', 2.7],
        // Gemma
        ['gemma-2-27b', 27],
        ['gemma-2-9b', 9],
        ['gemma-2-2b', 2],
        ['gemma-7b', 7],
        ['gemma-2b', 2],
        // Qwen codenames without N B
        ['qwen2.5-72b', 72],
        ['qwen2.5-32b', 32],
        ['qwen2.5-14b', 14],
        ['qwen2.5-7b', 7],
        ['qwen2.5-3b', 3],
        ['qwen2.5-1.5b', 1.5],
        ['qwen2.5-0.5b', 0.5],
        // DeepSeek
        ['deepseek-r1-distill-qwen-32b', 32],
        ['deepseek-r1-distill-qwen-14b', 14],
        ['deepseek-r1-distill-qwen-7b', 7],
        ['deepseek-r1-distill-llama-70b', 70],
        ['deepseek-r1-distill-llama-8b', 8],
    ];
    for (const [needle, params] of aliases) {
        if (lower.includes(needle)) return params;
    }
    return null;
}

/**
 * Rough params-in-billions from a repo/file name. Order (same as Swift):
 * 1) MoE `totalB-activeB` shapes (in "35b-a3b" the last-token rule would read the active count),
 * 2) explicit `<n>B` tokens (last wins — version numbers like 3.2 come first),
 * 3) well-known family codenames (Mistral-Large has no "123B" in the slug),
 * 4) fallback 7 so fitness stays conservative rather than "unknown = free".
 */
export function estimatedParams(name: string): number {
    const lower = name.toLowerCase();
    const moe = detectMoE(lower);
    if (moe) return moe.totalParamsB;
    const fromToken = paramsFromExplicitBToken(lower);
    if (fromToken !== null) return fromToken;
    const fromAlias = paramsFromKnownAlias(lower);
    if (fromAlias !== null) return fromAlias;
    return 7;
}

/** One-line, honest description for the inline detail panel (no network card fetch). */
export function detailBlurb(hit: HFModelHit): string {
    const parts: string[] = [];
    const params = estimatedParams(hit.id);
    if (params > 0) {
        parts.push(`~${Number.isInteger(params) ? params : params.toFixed(1)}B-class`);
    }
    if (hit.pipelineTag && hit.pipelineTag.length > 0) {
        parts.push(hit.pipelineTag.replace(/-/g, ' '));
    } else if (hit.tags.some((tag) => {
        const lower = tag.toLowerCase();
        return lower.includes('instruct') || lower.includes('chat');
    })) {
        parts.push('instruct / chat');
    }
    parts.push('community GGUF (not Quenderin-vetted)');
    if (hit.gated) parts.push('license gate on Hugging Face');
    return parts.join(' · ');
}

/** The repo's Hub page. */
export function hubUrl(id: string): string {
    return `${HUB_BASE}/${id}`;
}

/** GET search URL — the same query HF's public API serves the Apple app. */
export function searchUrl(query: string): string {
    const params: ReadonlyArray<readonly [string, string]> = [
        ['search', query],
        ['filter', 'gguf'],
        ['sort', 'downloads'],
        ['direction', '-1'],
        ['limit', '25'],
    ];
    const encoded = params
        .map(([name, value]) => `${name}=${encodeURIComponent(value)}`)
        .join('&');
    return `${SEARCH_BASE}?${encoded}`;
}

/** GET a repo's file listing with blob sizes and LFS oids. */
export function quantsUrl(repo: string): string {
    return `${SEARCH_BASE}/${repo}?blobs=true`;
}

/** Swift's `urlPathAllowed` charset: RFC 3986 pchar (unreserved + sub-delims + ":" / "@"). */
const URL_PATH_SAFE = /[A-Za-z0-9\-._~!$&'()*+,;=:@/]/;

/** Percent-encode one path component, keeping the characters Swift's URLPathAllowed keeps. */
function encodePathComponent(value: string): string {
    let out = '';
    for (const byte of Buffer.from(value, 'utf8')) {
        const char = String.fromCharCode(byte);
        out += byte < 0x80 && URL_PATH_SAFE.test(char)
            ? char
            : `%${byte.toString(16).toUpperCase().padStart(2, '0')}`;
    }
    return out;
}

/** The real HF resolve URL; the filename is percent-encoded, never used as a local path. */
export function quantDownloadUrl(repo: string, filename: string): string | null {
    if (!isValidRepo(repo) || !isValidFilename(filename)) return null;
    return `${HUB_BASE}/${repo}/resolve/main/${encodePathComponent(filename)}?download=true`;
}

const REPO_PATTERN = /^[A-Za-z0-9][\w.-]*\/[\w.-]+$/;

/** Repo must be `owner/name`, matching the Hub's URL-safe charset, with no dot segments. */
export function isValidRepo(repo: string): boolean {
    if (!REPO_PATTERN.test(repo)) return false;
    const name = repo.slice(repo.indexOf('/') + 1);
    return name !== '.' && name !== '..';
}

/** A quant filename must be a plain local name ending in `.gguf`, never a path. */
export function isValidFilename(filename: string): boolean {
    if (!filename.toLowerCase().endsWith('.gguf')) return false;
    if (filename === '.' || filename === '..') return false;
    if (filename.includes('/') || filename.includes('\\')) return false;
    if (filename.includes('..')) return false;
    // Control characters have no business in an on-disk model name.
    for (const char of filename) {
        const code = char.codePointAt(0) ?? 0;
        if (code <= 0x1f || code === 0x7f) return false;
    }
    return true;
}

/**
 * A collision-safe, filesystem-legal local filename: the sanitised repo + `__` + the original
 * filename. Caps the repo slug at 100 characters and the whole component at 200 UTF-8 bytes,
 * trimming from the tail while keeping the `.gguf` extension.
 */
export function safeLocalFilename(repo: string, filename: string): string {
    const keep = /[\p{L}\p{N}.-]/u;
    const slug = Array.from(repo, (char) => (keep.test(char) ? char : '_')).join('');
    const cappedSlug = Array.from(slug).slice(0, 100).join('');
    const combined = `${cappedSlug}__${filename}`;
    const maxBytes = 200;
    if (Buffer.byteLength(combined, 'utf8') <= maxBytes) return combined;

    const dot = filename.lastIndexOf('.');
    const extension = dot > 0 ? filename.slice(dot + 1) : '';
    const suffix = extension.length > 0 ? `.${extension}` : '';
    let head = combined;
    while (head.length > 0 && Buffer.byteLength(head, 'utf8') + Buffer.byteLength(suffix, 'utf8') > maxBytes) {
        head = Array.from(head).slice(0, -1).join('');
    }
    return head + suffix;
}

/** `ModelArtifactSet.looksLikeSplitFilename` — shard parts, not standalone quants. */
export function looksLikeSplitFilename(filename: string): boolean {
    return /-\d{5}-of-\d{5}\.gguf$/i.test(filename);
}

function decodeJson(input: unknown): unknown {
    if (typeof input === 'string') return JSON.parse(input);
    if (input instanceof Uint8Array) return JSON.parse(Buffer.from(input).toString('utf8'));
    return input;
}

function asRecord(value: unknown): Record<string, unknown> | null {
    return typeof value === 'object' && value !== null && !Array.isArray(value)
        ? value as Record<string, unknown>
        : null;
}

function asNumber(value: unknown): number | undefined {
    return typeof value === 'number' && Number.isFinite(value) ? value : undefined;
}

/** Parse the `/api/models` array shape. Malformed JSON throws; a non-array yields []. */
export function parseSearch(input: unknown): HFModelHit[] {
    const array = decodeJson(input);
    if (!Array.isArray(array)) return [];

    const hits: HFModelHit[] = [];
    for (const raw of array) {
        const model = asRecord(raw);
        if (!model || typeof model.id !== 'string') continue;
        const tags = Array.isArray(model.tags)
            ? model.tags.filter((tag): tag is string => typeof tag === 'string')
            : [];
        hits.push({
            id: model.id,
            downloads: asNumber(model.downloads) ?? 0,
            gated: isGated(model.gated),
            likes: asNumber(model.likes) ?? 0,
            tags,
            pipelineTag: typeof model.pipeline_tag === 'string' ? model.pipeline_tag : null,
        });
    }
    return hits;
}

/**
 * Parse a repo's `/api/models/<repo>?blobs=true` response: keep only standalone `.gguf`
 * siblings, prefer the LFS size and oid (the pointer `size` is tiny), and default absent
 * sizes to 0 exactly like the Swift parser.
 */
export function parseQuants(repo: string, input: unknown): HFQuant[] {
    const object = asRecord(decodeJson(input));
    if (!object || !Array.isArray(object.siblings)) return [];

    const quants: HFQuant[] = [];
    for (const raw of object.siblings) {
        const sibling = asRecord(raw);
        if (!sibling || typeof sibling.rfilename !== 'string') continue;
        const name = sibling.rfilename;
        if (!name.toLowerCase().endsWith('.gguf')) continue;
        if (looksLikeSplitFilename(name)) continue;

        const lfs = asRecord(sibling.lfs);
        const lfsSize = asNumber(lfs?.size);
        const sizeBytes = lfsSize !== undefined ? lfsSize : (asNumber(sibling.size) ?? 0);
        quants.push({
            repo,
            filename: name,
            sizeBytes,
            sha256: typeof lfs?.oid === 'string' ? lfs.oid : null,
        });
    }
    return quants;
}

function assertOk(response: HuggingFaceFetchResponse, what: string): void {
    if (!response.ok) {
        throw new HuggingFaceRequestError(
            `Hugging Face ${what} failed (HTTP ${response.status}).`,
            response.status,
        );
    }
}

const defaultFetch: HuggingFaceFetch = (url) => fetch(url);

/**
 * Build a client over an injectable fetch. Production uses global `fetch`; tests pass a
 * canned implementation so no request leaves the process.
 */
export function createHuggingFaceClient(fetchImpl: HuggingFaceFetch = defaultFetch): HuggingFaceClient {
    return {
        async search(query: string): Promise<HFModelHit[]> {
            const response = await fetchImpl(searchUrl(query));
            assertOk(response, 'search');
            return parseSearch(await response.json());
        },
        async quants(repo: string): Promise<HFQuant[]> {
            if (!isValidRepo(repo)) {
                throw new HuggingFaceRequestError(`Invalid Hugging Face repo: ${repo}`);
            }
            const response = await fetchImpl(quantsUrl(repo));
            assertOk(response, 'file listing');
            return parseQuants(repo, await response.json());
        },
    };
}
