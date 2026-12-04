/**
 * ARITMÉTICA MONETARIA EXACTA EN CENTAVOS ENTEROS (ESPEJO DE Money.java / BigDecimal)
 *
 * Elimina errores de punto flotante binario IEEE-754 (p. ej. 0.1 + 0.2 = 0.30000000000000004)
 * operando siempre sobre enteros exactos (centavos = 10^-2) con redondeo determinista HALF_UP.
 */

const SCALE = 100;

/** Redondeo determinista HALF_UP igual a BigDecimal RoundingMode.HALF_UP */
export function roundHalfUp(value: number, decimals = 0): number {
  if (!Number.isFinite(value)) return 0;
  const factor = Math.pow(10, decimals);
  const shifted = value * factor;
  // Compensar micro-ruido IEEE-754 (1e-11) antes de redondear HALF_UP
  const absShifted = Math.abs(shifted) + 1e-11;
  const roundedAbs = Math.floor(absShifted + 0.5);
  return (shifted < 0 ? -roundedAbs : roundedAbs) / factor;
}

/** Convierte un monto monetario a centavos enteros exactos (BigInt) */
export function toCents(amount: number): bigint {
  if (!Number.isFinite(amount)) return 0n;
  return BigInt(Math.trunc(roundHalfUp(amount * SCALE, 0)));
}

/** Convierte centavos enteros (BigInt) a número exacto con 2 decimales */
export function fromCents(cents: bigint): number {
  return Number(cents) / SCALE;
}

export function addMoney(a: number, b: number): number {
  return fromCents(toCents(a) + toCents(b));
}

export function subMoney(a: number, b: number): number {
  return fromCents(toCents(a) - toCents(b));
}

export function sumMoney(values: number[]): number {
  let acc = 0n;
  for (const v of values) {
    acc += toCents(v);
  }
  return fromCents(acc);
}

/** Multiplica monto por tasa con precisión entera en base 10^6 y redondeo HALF_UP a pesos o centavos */
export function multiplyRateHalfUp(amount: number, rate: number, decimals = 0): number {
  const amountCents = toCents(amount);
  const rateMicros = BigInt(Math.trunc(roundHalfUp(rate * 1_000_000, 0)));
  // amountCents * rateMicros tiene escala 10^8 respecto a pesos enteros
  const numerator = amountCents * rateMicros;
  const divisor = decimals === 0 ? 100_000_000n : 1_000_000n;
  const absNum = numerator < 0n ? -numerator : numerator;
  const quotient = (absNum + divisor / 2n) / divisor;
  const signed = numerator < 0n ? -quotient : quotient;
  return decimals === 0 ? Number(signed) : Number(signed) / SCALE;
}

/** Divide monto por divisor entero con redondeo HALF_UP */
export function divideIntHalfUp(amount: number, divisor: number, decimals = 0): number {
  if (!Number.isFinite(divisor) || divisor <= 0) {
    throw new Error('El divisor debe ser mayor a 0');
  }
  const d = BigInt(Math.trunc(divisor));
  const amountCents = toCents(amount);
  const absCents = amountCents < 0n ? -amountCents : amountCents;
  if (decimals === 0) {
    const scaleDiv = d * 100n;
    const q = (absCents + scaleDiv / 2n) / scaleDiv;
    return Number(amountCents < 0n ? -q : q);
  }
  const q = (absCents + d / 2n) / d;
  return fromCents(amountCents < 0n ? -q : q);
}

/** Redondea hacia arriba al siguiente millar exacto ($1.000) usando enteros (sin errores binarios) */
export function ceilToThousand(amount: number): number {
  const cents = toCents(amount);
  if (cents <= 0n) return 0;
  const thousandCents = 100_000n; // $1.000 = 100.000 centavos
  const thousands = (cents + thousandCents - 1n) / thousandCents;
  return Number(thousands * 1000n);
}
