/**
 * BÓVEDA AISLADA DE SECRETOS LOCALES (Tokens de sesión y credenciales recordadas)
 *
 * Separa el almacenamiento de secretos críticos del almacén general de cartera
 * y protege los valores en reposo mediante cifrado autenticado (PBKDF2 + Encrypt-then-MAC)
 * atado a una clave por instalación/dispositivo, sin almacenar tokens ni claves en texto claro.
 */

import AsyncStorage from '@react-native-async-storage/async-storage';
import { encryptBackupData, decryptBackupData, generateCryptoSalt } from '../../core/utils/security';

const VAULT_PREFIX = '@kredia_secure_vault_v1::';
const DEVICE_KEY_STORAGE = '@kredia_device_binding_key_v1';

export interface SecureVaultAdapter {
  getItem(key: string): Promise<string | null>;
  setItem(key: string, value: string): Promise<void>;
  removeItem(key: string): Promise<void>;
}

const defaultAdapter: SecureVaultAdapter = {
  getItem: async (key: string) => {
    try {
      if (typeof window !== 'undefined' && window.localStorage) {
        const val = window.localStorage.getItem(key);
        if (val !== null) return val;
      }
    } catch {}
    try {
      return await AsyncStorage.getItem(key);
    } catch {
      return null;
    }
  },
  setItem: async (key: string, value: string) => {
    try {
      if (typeof window !== 'undefined' && window.localStorage) {
        window.localStorage.setItem(key, value);
      }
    } catch {}
    try {
      await AsyncStorage.setItem(key, value);
    } catch {}
  },
  removeItem: async (key: string) => {
    try {
      if (typeof window !== 'undefined' && window.localStorage) {
        window.localStorage.removeItem(key);
      }
    } catch {}
    try {
      await AsyncStorage.removeItem(key);
    } catch {}
  },
};

class SecureVaultService {
  private adapter: SecureVaultAdapter = defaultAdapter;
  private cachedDeviceSecret: string | null = null;

  public setAdapter(adapter: SecureVaultAdapter): void {
    this.adapter = adapter;
    this.cachedDeviceSecret = null;
  }

  public async getDeviceId(): Promise<string> {
    const secret = await this.getOrCreateDeviceSecret();
    return `dev-${secret.slice(0, 16)}`;
  }

  private async getOrCreateDeviceSecret(): Promise<string> {
    if (this.cachedDeviceSecret) return this.cachedDeviceSecret;
    let secret = await this.adapter.getItem(DEVICE_KEY_STORAGE);
    if (!secret || secret.trim().length < 24) {
      secret = generateCryptoSalt(32);
      await this.adapter.setItem(DEVICE_KEY_STORAGE, secret);
    }
    this.cachedDeviceSecret = secret;
    return secret;
  }

  public async setSecret(name: string, plainValue: string): Promise<void> {
    const clean = (plainValue || '').trim();
    if (!clean) {
      await this.removeSecret(name);
      return;
    }
    const key = await this.getOrCreateDeviceSecret();
    const wrapped = encryptBackupData(clean, `kredia-vault::${name}::${key}`);
    await this.adapter.setItem(`${VAULT_PREFIX}${name}`, wrapped);
  }

  public async getSecret(name: string): Promise<string | null> {
    const raw = await this.adapter.getItem(`${VAULT_PREFIX}${name}`);
    if (!raw) return null;
    try {
      const key = await this.getOrCreateDeviceSecret();
      return decryptBackupData(raw, `kredia-vault::${name}::${key}`);
    } catch {
      return null;
    }
  }

  public async removeSecret(name: string): Promise<void> {
    await this.adapter.removeItem(`${VAULT_PREFIX}${name}`);
  }
}

export const secureVault = new SecureVaultService();
