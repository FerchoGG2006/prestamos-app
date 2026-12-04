import {
  hashPassword,
  verifyPassword,
  encryptBackupData,
  decryptBackupData,
  mobileLoginLockout,
} from '../security';
import { secureVault } from '../../../infrastructure/storage/secure-vault';
import {
  addMoney,
  subMoney,
  multiplyRateHalfUp,
  ceilToThousand,
} from '../../domain/money';
import {
  calculateFrenchLoanSummary,
  calculateEffectiveAnnualRatePercent,
  evaluateUsuryCompliance,
  calculateInternalCreditScore,
} from '../../domain/calculator';
import { perfMonitor, scrubTelemetryMetadata } from '../../../infrastructure/telemetry/perf-monitor';

function assertEqual(actual: unknown, expected: unknown, label: string): void {
  if (actual !== expected) {
    throw new Error(`${label}: expected ${String(expected)} but got ${String(actual)}`);
  }
}

function assertOk(condition: boolean, label: string): void {
  if (!condition) {
    throw new Error(`Assertion failed: ${label}`);
  }
}

function assertThrows(fn: () => unknown, label: string): void {
  let threw = false;
  try {
    fn();
  } catch {
    threw = true;
  }
  if (!threw) {
    throw new Error(`Expected error to be thrown: ${label}`);
  }
}

export const fintechTier1HardeningTests = (async () => {
  // 1. Hashing unificado PBKDF2-HMAC-SHA256 + sin fallback a texto plano
  const hash = hashPassword('ClaveFintech2026!');
  assertOk(/^[0-9a-f]{32}\$[0-9a-f]{64}$/.test(hash), 'hashPassword debe generar formato PBKDF2 unificado 32hex$64hex');
  assertEqual(verifyPassword('ClaveFintech2026!', hash), true, 'PBKDF2 valida clave correcta');
  assertEqual(verifyPassword('OtraClave!', hash), false, 'PBKDF2 rechaza clave incorrecta');
  assertEqual(verifyPassword('ClavePlana2026!', 'ClavePlana2026!'), false, 'verifyPassword NUNCA debe aceptar texto plano');

  // 2. Cifrado autenticado Encrypt-then-MAC (kredia_backup_enc_v2) + detección de manipulación de 1 carácter
  const payload = JSON.stringify({ office: 'Kredia Test', balance: 1500000, utf8: 'Bogotá ñ €' });
  const encrypted = encryptBackupData(payload, 'LlaveMaestra#2026');
  const parsed = JSON.parse(encrypted);
  assertEqual(parsed.format, 'kredia_backup_enc_v2', 'Formato cifrado v2 Encrypt-then-MAC');
  assertEqual(decryptBackupData(encrypted, 'LlaveMaestra#2026'), payload, 'Descifrado v2 exacto');
  assertThrows(() => decryptBackupData(encrypted, 'ClaveIncorrecta'), 'Clave incorrecta debe lanzar error');

  const tampered = JSON.stringify({
    ...parsed,
    payload: (parsed.payload[0] === 'a' ? 'b' : 'a') + parsed.payload.slice(1),
  });
  assertThrows(() => decryptBackupData(tampered, 'LlaveMaestra#2026'), 'Payload alterado debe fallar verificación MAC');

  // 3. Bóveda segura aislada (sin texto plano en el adaptador subyacente)
  const mem = new Map<string, string>();
  secureVault.setAdapter({
    getItem: async (k) => mem.get(k) ?? null,
    setItem: async (k, v) => { mem.set(k, v); },
    removeItem: async (k) => { mem.delete(k); },
  });
  await secureVault.setSecret('cloud_session_token', 'tok-super-secreto-xyz');
  const rawStored = Array.from(mem.values()).join('\n');
  assertEqual(rawStored.includes('tok-super-secreto-xyz'), false, 'El token nunca debe quedar en texto plano');
  assertEqual(await secureVault.getSecret('cloud_session_token'), 'tok-super-secreto-xyz', 'Lectura descifrada de bóveda');
  const devId = await secureVault.getDeviceId();
  assertOk(devId.startsWith('dev-'), 'Device ID generado correctamente');

  // 4. Lockout contra fuerza bruta (5 fallos -> bloqueo 15 min)
  mobileLoginLockout.resetAll();
  const baseNow = 1_700_000_000_000;
  for (let i = 0; i < 4; i++) {
    const r = mobileLoginLockout.recordFailure('admin_test', baseNow + i * 1000);
    assertEqual(r.locked, false, `Intento ${i + 1} aún no bloquea`);
  }
  const fifth = mobileLoginLockout.recordFailure('admin_test', baseNow + 5000);
  assertEqual(fifth.locked, true, '5to intento activa lockout');
  assertEqual(mobileLoginLockout.check('admin_test', baseNow + 10_000).locked, true, 'Sigue bloqueado durante ventana');
  assertEqual(mobileLoginLockout.check('admin_test', baseNow + 16 * 60 * 1000).locked, false, 'Desbloqueado tras 15 min');
  mobileLoginLockout.clear('admin_test');

  // 5. Exactitud monetaria entera sin drift IEEE-754
  assertEqual(addMoney(0.1, 0.2), 0.3, '0.1 + 0.2 === 0.3 exacto');
  assertEqual(subMoney(1000.3, 0.1), 1000.2, '1000.3 - 0.1 === 1000.2 exacto');
  assertEqual(multiplyRateHalfUp(350000, 0.05, 0), 17500, 'Papelería 5% exacta');
  assertEqual(ceilToThousand(17500), 18000, 'Redondeo al siguiente millar exacto');

  // 6. Amortización francesa + EA% + cumplimiento usura + scoring interno
  const french = calculateFrenchLoanSummary(1_000_000, 0.02, 12);
  const sumPrincipal = french.schedule.reduce((acc, r) => addMoney(acc, r.principalPortion), 0);
  assertEqual(sumPrincipal, 1_000_000, 'Suma de amortización a capital == capital inicial');
  assertEqual(french.schedule[11].remainingPrincipal, 0, 'Saldo final francés == 0');

  const ea = calculateEffectiveAnnualRatePercent(1_000_000, french.regularInstallment, 12, 'MONTHLY');
  assertOk(ea > 25 && ea < 28.5, `EA esperada ~26.82%, recibida ${ea}`);
  assertEqual(evaluateUsuryCompliance(ea, 30).exceedsCap, false, 'EA 26.82% dentro de tope 30%');
  assertEqual(evaluateUsuryCompliance(ea, 20).exceedsCap, true, 'EA 26.82% excede tope 20%');

  const scoreA = calculateInternalCreditScore({
    completedLoansCount: 4,
    totalInstallmentsEvaluated: 40,
    onTimeInstallments: 40,
    currentOverdueDays: 0,
    brokenPromisesCount: 0,
    lastLoanPrincipal: 300_000,
  });
  const scoreD = calculateInternalCreditScore({
    completedLoansCount: 0,
    totalInstallmentsEvaluated: 10,
    onTimeInstallments: 2,
    currentOverdueDays: 35,
    brokenPromisesCount: 3,
    lastLoanPrincipal: 300_000,
  });
  assertEqual(scoreA.band, 'A', 'Cliente puntual es banda A');
  assertEqual(scoreD.band, 'D', 'Cliente moroso es banda D');
  assertOk(scoreA.recommendedLimit > 300_000, 'Banda A amplía cupo sugerido');
  assertEqual(scoreD.recommendedLimit, 0, 'Banda D bloquea cupo automático');

  // 7. Telemetría sanitizada sin PII
  const scrubbed = scrubTelemetryMetadata({
    password: 'abc',
    cedula: '1020456789',
    phone: '3005390069',
    msg: 'Fallo al cargar cliente 1020456789',
    okCount: 15,
  });
  assertEqual(scrubbed.password, '[REDACTED]', 'password redacted');
  assertEqual(scrubbed.cedula, '[REDACTED]', 'cedula redacted');
  assertEqual(scrubbed.phone, '[REDACTED]', 'phone redacted');
  assertEqual(String(scrubbed.msg).includes('1020456789'), false, 'inline numeric ID redacted');
  assertEqual(scrubbed.okCount, 15, 'non-PII numeric metric preserved');

  perfMonitor.recordEvent({ category: 'SYNC', eventCode: 'TEST_PING', durationMs: 42, metadata: { token: 'secret' } });
  const flushed = await perfMonitor.flushToCloud('off-test', async (_officeId, batch) => {
    assertOk(batch.length >= 1, 'Batch has telemetry events');
    assertEqual(batch[0].metadata.token, '[REDACTED]', 'token redacted in batch');
    return true;
  });
  assertOk(flushed >= 1, 'Flushed telemetry count >= 1');

  console.log('✅ fintech-tier1-hardening.test.ts: ALL PASSED');
})();
