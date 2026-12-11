import { describe, it, expect } from 'vitest';
import {
    createHuggingFaceClient,
    detailBlurb,
    estimatedParams,
    hubUrl,
    isGated,
    isValidFilename,
    isValidRepo,
    parseQuants,
    parseSearch,
    quantDownloadUrl,
    quantLabel,
    quantsUrl,
    safeLocalFilename,
    searchUrl,
    type HuggingFaceFetch,
} from '../src/services/huggingFaceSearch.js';

// Ports apple/QuenderinKit/Tests/QuenderinKitTests/HuggingFaceModelSearchTests.swift.
// Every case is canned JSON or a fake fetch; no test makes a network call.

describe('parseSearch', () => {
    it('extracts id, downloads and gating', () => {
        const json = JSON.stringify([
            {
                id: 'bartowski/Meta-Llama-3.1-8B-Instruct-GGUF',
                downloads: 271546,
                gated: false,
                likes: 12,
                tags: ['gguf', 'text-generation'],
                pipeline_tag: 'text-generation',
            },
            { id: 'meta-llama/Llama-3.1-8B-Instruct', downloads: 9000000, gated: 'manual' },
        ]);

        const hits = parseSearch(json);
        expect(hits).toHaveLength(2);
        expect(hits[0].id).toBe('bartowski/Meta-Llama-3.1-8B-Instruct-GGUF');
        expect(hits[0].downloads).toBe(271546);
        expect(hits[0].gated).toBe(false);
        expect(hits[1].gated).toBe(true);
        expect(hits[0].likes).toBe(12);
        expect(hits[0].pipelineTag).toBe('text-generation');
        expect(detailBlurb(hits[0])).toContain('community GGUF (not Quenderin-vetted)');
        expect(hubUrl(hits[0].id)).toBe(
            'https://huggingface.co/bartowski/Meta-Llama-3.1-8B-Instruct-GGUF',
        );
    });

    it('treats "auto" and "manual" as gated, and false-ish strings as open', () => {
        expect(isGated(false)).toBe(false);
        expect(isGated('false')).toBe(false);
        expect(isGated('')).toBe(false);
        expect(isGated('auto')).toBe(true);
        expect(isGated('manual')).toBe(true);
        expect(isGated(undefined)).toBe(false);

        const hits = parseSearch(JSON.stringify([
            { id: 'a/One-GGUF', gated: 'auto', tags: [], pipeline_tag: null },
            { id: 'b/Two-GGUF', gated: 'false' },
        ]));
        expect(hits.map((hit) => hit.gated)).toEqual([true, false]);
    });

    it('drops entries without an id and tolerates non-arrays', () => {
        expect(parseSearch('[{"downloads":1},{"id":"ok/Repo-GGUF"}]')).toHaveLength(1);
        expect(parseSearch('{"id":"not-an-array"}')).toEqual([]);
        expect(() => parseSearch('{')).toThrow();
    });

    it('blurbs codenames and the Hugging Face license gate honestly', () => {
        const [hit] = parseSearch(JSON.stringify([{
            id: 'MaziyarPanahi/Mistral-Large-Instruct-2411-GGUF',
            gated: 'manual',
            tags: ['gguf'],
            pipeline_tag: null,
        }]));
        const blurb = detailBlurb(hit);
        expect(blurb).toContain('~123B-class');
        expect(blurb).toContain('community GGUF (not Quenderin-vetted)');
        expect(blurb).toContain('license gate on Hugging Face');
    });

    it('falls back to instruct / chat when no pipeline tag is present', () => {
        const [hit] = parseSearch(JSON.stringify([{
            id: 'acme/Chat-Model-GGUF',
            tags: ['gguf', 'Chat'],
        }]));
        expect(detailBlurb(hit)).toContain('instruct / chat');
    });
});

describe('parseQuants', () => {
    it('keeps only GGUF files, with LFS size and sha256', () => {
        const json = JSON.stringify({
            siblings: [
                { rfilename: 'README.md', size: 1200 },
                { rfilename: 'Model-Q4_K_M.gguf', size: 10, lfs: { oid: 'abc123', size: 4700000000 } },
                { rfilename: 'Model-IQ3_XS.gguf', lfs: { oid: 'def456', size: 3500000000 } },
            ],
        });

        const quants = parseQuants('acme/Model-GGUF', json);
        expect(quants).toHaveLength(2);
        expect(quants[0].filename).toBe('Model-Q4_K_M.gguf');
        expect(quants[0].sizeBytes).toBe(4700000000);
        expect(quants[0].sha256).toBe('abc123');
        expect(quantLabel(quants[0].filename)).toBe('Q4_K_M');
        expect(quantLabel(quants[1].filename)).toBe('IQ3_XS');
        expect(quantDownloadUrl(quants[0].repo, quants[0].filename)).toBe(
            'https://huggingface.co/acme/Model-GGUF/resolve/main/Model-Q4_K_M.gguf?download=true',
        );
    });

    it('filters shard parts but keeps standalone quants', () => {
        const json = JSON.stringify({
            siblings: [
                { rfilename: 'Model-Q4_K_M-00001-of-00002.gguf', lfs: { size: 1 } },
                { rfilename: 'Model-Q4_K_M.gguf', lfs: { size: 2 } },
            ],
        });
        expect(parseQuants('acme/Model-GGUF', json).map((quant) => quant.filename))
            .toEqual(['Model-Q4_K_M.gguf']);
    });

    it('defaults missing sizes to zero and missing oids to null', () => {
        const [quant] = parseQuants('acme/Model-GGUF', JSON.stringify({
            siblings: [{ rfilename: 'Model.Q8_0.gguf' }],
        }));
        expect(quant.sizeBytes).toBe(0);
        expect(quant.sha256).toBeNull();
    });

    it('returns [] for a response without a siblings array', () => {
        expect(parseQuants('acme/Model-GGUF', '{}')).toEqual([]);
        expect(parseQuants('acme/Model-GGUF', '{"siblings":{}}')).toEqual([]);
    });
});

describe('URL builders', () => {
    it('percent-encodes the filename so a space is downloadable', () => {
        const url = quantDownloadUrl('acme/Model-GGUF', 'model (v2)-Q4_K_M.gguf');
        expect(url).not.toBeNull();
        expect(url).toContain('%20');
        expect(url).toContain('model%20(v2)-Q4_K_M.gguf');
        expect(url?.endsWith('?download=true')).toBe(true);
    });

    it('builds the exact search query the Apple app uses', () => {
        expect(searchUrl('llama 3')).toBe(
            'https://huggingface.co/api/models?search=llama%203&filter=gguf&sort=downloads&direction=-1&limit=25',
        );
        expect(quantsUrl('acme/Model-GGUF')).toBe(
            'https://huggingface.co/api/models/acme/Model-GGUF?blobs=true',
        );
    });
});

describe('quantLabel', () => {
    it('finds the tag case-insensitively and falls back to GGUF', () => {
        expect(quantLabel('foo.Q8_0.gguf')).toBe('Q8_0');
        expect(quantLabel('foo-iq4_nl.gguf')).toBe('IQ4_NL');
        expect(quantLabel('plain-model.gguf')).toBe('GGUF');
    });
});

describe('estimatedParams', () => {
    it('picks the size token, not the version', () => {
        expect(estimatedParams('Meta-Llama-3.1-8B-Instruct')).toBeCloseTo(8);
        expect(estimatedParams('Llama-3.2-1B-Instruct')).toBeCloseTo(1);
        expect(estimatedParams('Qwen2.5-Coder-7B')).toBeCloseTo(7);
        expect(estimatedParams('some-mystery-model')).toBeCloseTo(7);
    });

    it('knows family codenames instead of collapsing everything to 7B', () => {
        expect(estimatedParams('MaziyarPanahi/Mistral-Large-Instruct-2411-GGUF')).toBeCloseTo(123, 1);
        expect(estimatedParams('MaziyarPanahi/Mistral-Small-Instruct-2409-GGUF')).toBeCloseTo(22, 1);
        expect(estimatedParams('MaziyarPanahi/Mistral-Nemo-Instruct-2407-GGUF')).toBeCloseTo(12, 1);
        expect(estimatedParams('TheBloke/Mistral-7B-Instruct-v0.2-GGUF')).toBeCloseTo(7, 1);
        expect(estimatedParams('someone/Phi-3-mini-4k-instruct-GGUF')).toBeCloseTo(3.8, 1);
    });

    it('reads total params from MoE names rather than the active count', () => {
        expect(estimatedParams('Qwen3-30B-A3B-Q4_K_M')).toBeCloseTo(30);
        expect(estimatedParams('unsloth/Qwen3.6-35B-A3B-GGUF')).toBeCloseTo(35);
        expect(estimatedParams('qwen3-235b-a22b')).toBeCloseTo(235);
        expect(estimatedParams('weird-3b-a35b')).toBeCloseTo(35, 1);
    });
});

describe('repo and filename validation', () => {
    it('accepts only owner/name repos with the Hub-safe charset', () => {
        expect(isValidRepo('acme/Model-GGUF')).toBe(true);
        expect(isValidRepo('bartowski/Meta-Llama-3.1-8B-Instruct-GGUF')).toBe(true);
        for (const repo of ['acme', '/Model', 'acme/', 'acme/..', 'acme/.', '../repo',
            '-acme/Model', 'acme/Model GGUF', 'acme/Model?x=1']) {
            expect(isValidRepo(repo), repo).toBe(false);
        }
    });

    it('accepts plain .gguf names and rejects paths/traversal', () => {
        expect(isValidFilename('Model-Q4_K_M.gguf')).toBe(true);
        expect(isValidFilename('Model.GGUF')).toBe(true);
        for (const filename of ['Model.bin', 'Model.gguf/evil', 'dir/Model.gguf',
            '..\\Model.gguf', 'Model..gguf', '..', '']) {
            expect(isValidFilename(filename), filename).toBe(false);
        }
        expect(quantDownloadUrl('acme/Model-GGUF', '../Model.gguf')).toBeNull();
        expect(quantDownloadUrl('not-a-repo', 'Model.gguf')).toBeNull();
    });
});

describe('safeLocalFilename', () => {
    it('namespaces the local file by repo so same-named quants cannot collide', () => {
        expect(safeLocalFilename('acme/Model-GGUF', 'm-Q4_K_M.gguf'))
            .toBe('acme_Model-GGUF__m-Q4_K_M.gguf');
        expect(safeLocalFilename('other/Model-GGUF', 'm-Q4_K_M.gguf'))
            .not.toBe(safeLocalFilename('acme/Model-GGUF', 'm-Q4_K_M.gguf'));
    });

    it('sanitises illegal characters instead of joining a path', () => {
        expect(safeLocalFilename('a/b c', 'm.gguf')).toBe('a_b_c__m.gguf');
    });

    it('caps the whole component at 200 bytes and keeps .gguf', () => {
        const local = safeLocalFilename(`owner/${'r'.repeat(300)}`, `${'x'.repeat(300)}.gguf`);
        expect(Buffer.byteLength(local, 'utf8')).toBeLessThanOrEqual(200);
        expect(local.endsWith('.gguf')).toBe(true);
    });
});

describe('createHuggingFaceClient', () => {
    it('uses the injected fetch for search and quants without touching the network', async () => {
        const urls: string[] = [];
        const fetchImpl: HuggingFaceFetch = async (url) => {
            urls.push(url);
            if (url.includes('?blobs=true')) {
                return {
                    ok: true,
                    status: 200,
                    json: async () => ({
                        siblings: [{ rfilename: 'Model-Q4_K_M.gguf', lfs: { oid: 'abc', size: 42 } }],
                    }),
                };
            }
            return {
                ok: true,
                status: 200,
                json: async () => [{ id: 'acme/Model-GGUF', downloads: 3, gated: false }],
            };
        };

        const client = createHuggingFaceClient(fetchImpl);
        const hits = await client.search('acme llama');
        const quants = await client.quants('acme/Model-GGUF');

        expect(urls).toEqual([searchUrl('acme llama'), quantsUrl('acme/Model-GGUF')]);
        expect(hits[0].id).toBe('acme/Model-GGUF');
        expect(quants[0]).toMatchObject({
            repo: 'acme/Model-GGUF',
            filename: 'Model-Q4_K_M.gguf',
            sizeBytes: 42,
            sha256: 'abc',
        });
    });

    it('surfaces HTTP failures and rejects an unsafe repo before fetching', async () => {
        const client = createHuggingFaceClient(async () => ({
            ok: false,
            status: 503,
            json: async () => ({}),
        }));
        await expect(client.search('llama')).rejects.toThrow(/HTTP 503/);

        let called = false;
        const strict = createHuggingFaceClient(async () => {
            called = true;
            return { ok: true, status: 200, json: async () => ({}) };
        });
        await expect(strict.quants('../etc')).rejects.toThrow(/Invalid Hugging Face repo/);
        expect(called).toBe(false);
    });
});
