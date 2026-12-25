// Key management: generate, import nsec, NIP-07, ephemeral

import { generateSecretKey, getPublicKey, finalizeEvent } from 'https://esm.sh/nostr-tools@2/pure';
import { nsecEncode, decode as nip19Decode } from 'https://esm.sh/nostr-tools@2/nip19';
import { bytesToHex, hexToBytes } from 'https://esm.sh/@noble/hashes@1/utils';

/** Storage identifiers predate the rename; changing them would orphan a visitor's key. */
const STORAGE_KEY = 'roadstr_privkey';

let currentMode = null; // 'generate' | 'import' | 'ephemeral' | 'nip07'
let secretKeyHex = null;

/**
 * Initialize auth with the chosen mode.
 * @param {'generate'|'import'|'ephemeral'|'nip07'} mode
 * @param {object} [params] - Mode-specific params (e.g. { nsec } for import)
 * @returns {Promise<string>} Public key hex
 */
export async function initAuth(mode, params = {}) {
  const previous = { currentMode, secretKeyHex };
  currentMode = mode;
  secretKeyHex = null;
  try {
    return await startMode(mode, params);
  } catch (err) {
    // A sign-in that failed changes nothing: the identity from before stays
    ({ currentMode, secretKeyHex } = previous);
    throw err;
  }
}

async function startMode(mode, params) {
  switch (mode) {
    case 'generate': {
      // Check localStorage first
      const stored = localStorage.getItem(STORAGE_KEY);
      if (stored) {
        secretKeyHex = stored;
      } else {
        const sk = generateSecretKey();
        secretKeyHex = bytesToHex(sk);
        localStorage.setItem(STORAGE_KEY, secretKeyHex);
      }
      return getPublicKey(hexToBytes(secretKeyHex));
    }

    case 'import': {
      const { nsec } = params;
      if (!nsec) throw new Error('nsec required for import mode');
      const { type, data } = nip19Decode(nsec);
      if (type !== 'nsec') throw new Error('Invalid nsec');
      secretKeyHex = bytesToHex(data);
      localStorage.setItem(STORAGE_KEY, secretKeyHex);
      return getPublicKey(data);
    }

    case 'ephemeral': {
      // No stored key; fresh keypair per event
      return null;
    }

    case 'nip07': {
      if (!window.nostr) throw new Error('No NIP-07 extension found');
      const pubkey = await window.nostr.getPublicKey();
      return pubkey;
    }

    default:
      throw new Error(`Unknown auth mode: ${mode}`);
  }
}

/**
 * Get the current auth mode.
 */
export function getAuthMode() {
  return currentMode;
}

/**
 * Get the current public key.
 * @returns {Promise<string|null>} Hex pubkey
 */
export async function getPubkey() {
  switch (currentMode) {
    case 'generate':
    case 'import':
      return secretKeyHex ? getPublicKey(hexToBytes(secretKeyHex)) : null;
    case 'ephemeral':
      return null; // No persistent pubkey
    case 'nip07':
      return window.nostr ? window.nostr.getPublicKey() : null;
    default:
      return null;
  }
}

/**
 * Sign an unsigned event.
 * @param {object} unsignedEvent - Event without id/sig/pubkey
 * @returns {Promise<object>} Signed event with id, sig, pubkey
 */
export async function signEvent(unsignedEvent) {
  switch (currentMode) {
    case 'generate':
    case 'import': {
      if (!secretKeyHex) throw new Error('No key available');
      const sk = hexToBytes(secretKeyHex);
      return finalizeEvent(unsignedEvent, sk);
    }

    case 'ephemeral': {
      const sk = generateSecretKey();
      return finalizeEvent(unsignedEvent, sk);
    }

    case 'nip07': {
      if (!window.nostr) throw new Error('No NIP-07 extension');
      const pubkey = await window.nostr.getPublicKey();
      const eventWithPubkey = { ...unsignedEvent, pubkey };
      return window.nostr.signEvent(eventWithPubkey);
    }

    default: {
      // No auth mode set: use ephemeral key (anonymous)
      const sk = generateSecretKey();
      return finalizeEvent(unsignedEvent, sk);
    }
  }
}

/**
 * Clear stored keys and reset state.
 */
export function logout() {
  localStorage.removeItem(STORAGE_KEY);
  secretKeyHex = null;
  currentMode = null;
}

/**
 * Check if a stored key exists (for auto-login).
 */
export function hasStoredKey() {
  return !!localStorage.getItem(STORAGE_KEY);
}

/**
 * Get the stored nsec for display/backup.
 */
export function getStoredNsec() {
  const hex = localStorage.getItem(STORAGE_KEY);
  if (!hex) return null;
  return nsecEncode(hexToBytes(hex));
}
