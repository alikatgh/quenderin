import { describe, it, expect, beforeAll, afterAll } from 'vitest';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
    CommunityGgufIntegrityError,
    GGUF_MAGIC,
    hasGgufMagic,
    sha256File,
    verifyGgufFile,
} from '../src/services/communityGgufIntegrity.js';

// The community GGUF gate: bad magic, wrong size, or a bad HF LFS sha must never reach
// node-llama-cpp. Files are real temp files; no network is involved.
describe('communityGgufIntegrity', () => {
    let dir: string;
    let ggufPath: string;
    let htmlPath: string;
    let body: Buffer;
    let bodySha: string;

    beforeAll(() => {
        dir = fs.mkdtempSync(path.join(os.tmpdir(), 'quenderin-community-gguf-'));
        body = Buffer.concat([GGUF_MAGIC, Buffer.from('community gguf payload for testing')]);
        bodySha = crypto.createHash('sha256').update(body).digest('hex');

        ggufPath = path.join(dir, 'good.gguf');
        fs.writeFileSync(ggufPath, body);

        htmlPath = path.join(dir, 'oops.gguf');
        fs.writeFileSync(htmlPath, '<!doctype html><title>404 Not Found</title>');
    });

    afterAll(() => {
        fs.rmSync(dir, { recursive: true, force: true });
    });

    it('detects the GGUF magic header', () => {
        expect(hasGgufMagic(GGUF_MAGIC)).toBe(true);
        expect(hasGgufMagic(Buffer.from('GGUF and then some'))).toBe(true);
        expect(hasGgufMagic(Buffer.from('<htm'))).toBe(false);
        expect(hasGgufMagic(Buffer.from('GG'))).toBe(false);
    });

    it('computes a streaming SHA-256 that matches node:crypto', async () => {
        await expect(sha256File(ggufPath)).resolves.toBe(bodySha);
    });

    it('passes a valid GGUF with the exact size and checksum', async () => {
        await expect(verifyGgufFile(ggufPath, {
            sizeBytes: body.length,
            sha256: bodySha,
        })).resolves.toBeUndefined();
    });

    it('passes with size-only or an uppercase checksum', async () => {
        await expect(verifyGgufFile(ggufPath, { sizeBytes: body.length })).resolves.toBeUndefined();
        await expect(verifyGgufFile(ggufPath, {
            sizeBytes: body.length,
            sha256: bodySha.toUpperCase(),
        })).resolves.toBeUndefined();
    });

    it('rejects a non-GGUF file (HTML error page, corruption, etc.)', async () => {
        await expect(verifyGgufFile(htmlPath, { sizeBytes: fs.statSync(htmlPath).size }))
            .rejects.toBeInstanceOf(CommunityGgufIntegrityError);
    });

    it('rejects a truncated or oversized file', async () => {
        await expect(verifyGgufFile(ggufPath, { sizeBytes: body.length - 1 }))
            .rejects.toThrow(/size mismatch/);
        await expect(verifyGgufFile(ggufPath, { sizeBytes: body.length + 1 }))
            .rejects.toThrow(/size mismatch/);
    });

    it('rejects a checksum mismatch', async () => {
        await expect(verifyGgufFile(ggufPath, {
            sizeBytes: body.length,
            sha256: 'deadbeef',
        })).rejects.toThrow(/checksum mismatch/);
    });

    it('rejects a nonsensical expected size', async () => {
        await expect(verifyGgufFile(ggufPath, { sizeBytes: 0 }))
            .rejects.toThrow(/Invalid expected size/);
        await expect(verifyGgufFile(ggufPath, { sizeBytes: Number.NaN }))
            .rejects.toThrow(/Invalid expected size/);
    });

    it('rejects a missing file', async () => {
        await expect(verifyGgufFile(path.join(dir, 'missing.gguf'), { sizeBytes: 10 }))
            .rejects.toThrow();
    });
});
