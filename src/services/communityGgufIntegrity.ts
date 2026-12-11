import crypto from 'node:crypto';
import fs from 'node:fs';

/**
 * Integrity gate for community GGUF downloads from Hugging Face.
 *
 * A community upload is not Quenderin-vetted, so the bytes are checked before activation:
 *   1. the file MUST start with the GGUF magic header,
 *   2. the byte size MUST equal the size HF advertised, and
 *   3. when HF supplied an LFS oid, the streaming SHA-256 MUST match it.
 *
 * A failed check is the caller's signal to delete the partial file and surface an error;
 * this module never mutates or deletes anything itself.
 */

/** GGUF files begin with the 4-byte magic "GGUF" (0x47 0x47 0x55 0x46). */
export const GGUF_MAGIC = Buffer.from([0x47, 0x47, 0x55, 0x46]);

export interface GgufExpectation {
    /** Exact byte count HF advertised for this quant. */
    sizeBytes: number;
    /** HF LFS oid, when the file listing provided one. */
    sha256?: string | null;
}

export class CommunityGgufIntegrityError extends Error {
    constructor(message: string) {
        super(message);
        this.name = 'CommunityGgufIntegrityError';
    }
}

/** True iff the buffer's first 4 bytes are the GGUF magic header. */
export function hasGgufMagic(head: Buffer): boolean {
    return head.length >= 4 && head.subarray(0, 4).equals(GGUF_MAGIC);
}

/** Read the first `n` bytes of a file without loading the whole thing into memory. */
async function readHead(filePath: string, n: number): Promise<Buffer> {
    const handle = await fs.promises.open(filePath, 'r');
    try {
        const buffer = Buffer.alloc(n);
        const { bytesRead } = await handle.read(buffer, 0, n, 0);
        return buffer.subarray(0, bytesRead);
    } finally {
        await handle.close();
    }
}

/** Stream the file through SHA-256 (constant memory) → lowercase hex digest. */
export function sha256File(filePath: string, signal?: AbortSignal): Promise<string> {
    return new Promise((resolve, reject) => {
        const hash = crypto.createHash('sha256');
        const stream = fs.createReadStream(filePath, { signal });
        stream.on('error', reject);
        stream.on('data', (chunk) => hash.update(chunk));
        stream.on('end', () => resolve(hash.digest('hex')));
    });
}

/**
 * Verify a community GGUF before it is handed to node-llama-cpp. Throws
 * {@link CommunityGgufIntegrityError} on any mismatch.
 */
export async function verifyGgufFile(
    filePath: string,
    expected: GgufExpectation,
    signal?: AbortSignal,
): Promise<void> {
    signal?.throwIfAborted();

    const head = await readHead(filePath, 4);
    if (!hasGgufMagic(head)) {
        throw new CommunityGgufIntegrityError(
            `Downloaded file is not a valid GGUF model (bad magic: 0x${head.toString('hex') || '<empty>'}). ` +
            'The download was likely corrupted, truncated, or intercepted.',
        );
    }

    if (!Number.isSafeInteger(expected.sizeBytes) || expected.sizeBytes <= 0) {
        throw new CommunityGgufIntegrityError(
            `Invalid expected size for GGUF verification: ${expected.sizeBytes}.`,
        );
    }
    const { size } = await fs.promises.stat(filePath);
    if (size !== expected.sizeBytes) {
        throw new CommunityGgufIntegrityError(
            `Model size mismatch — expected ${expected.sizeBytes} bytes, got ${size}. ` +
            'The download is incomplete or truncated; refusing to activate it.',
        );
    }

    signal?.throwIfAborted();
    if (expected.sha256) {
        const actual = await sha256File(filePath, signal);
        if (actual.toLowerCase() !== expected.sha256.toLowerCase()) {
            throw new CommunityGgufIntegrityError(
                `Model checksum mismatch — expected SHA-256 ${expected.sha256}, got ${actual}. ` +
                'The file may have been tampered with or corrupted in transit; refusing to activate it.',
            );
        }
    }
}
