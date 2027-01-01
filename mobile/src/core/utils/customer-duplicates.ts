import { Customer } from '../domain/types';

export interface DuplicateCustomerMatch {
  customer: Customer;
  reasons: Array<'CÉDULA' | 'TELÉFONO' | 'NOMBRE SIMILAR'>;
  score: number;
  isArchived: boolean;
}

/**
 * Normaliza texto eliminando tildes, signos y espacios repetidos para comparar nombres
 * (ej. "Isabela Bermudez" coincide con "Isabella Bermúdez").
 */
export function normalizePersonText(raw?: string): string {
  if (!raw) return '';
  return raw
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

/**
 * Colapsa letras repetidas consecutivas (ej. "isabella" -> "isabela") para detectar
 * variantes ortográficas frecuentes en nombres en calle.
 */
function collapseRepeatedLetters(text: string): string {
  return text.replace(/([a-z])\1+/g, '$1');
}

export function normalizeDigits(raw?: string): string {
  if (!raw) return '';
  return raw.replace(/\D/g, '');
}

function phonesMatch(a?: string, b?: string): boolean {
  const da = normalizeDigits(a);
  const db = normalizeDigits(b);
  if (da.length < 7 || db.length < 7) return false;
  const tailA = da.slice(-10);
  const tailB = db.slice(-10);
  return tailA === tailB;
}

function namesLookSimilar(inputName: string, existingName: string): boolean {
  const normA = normalizePersonText(inputName);
  const normB = normalizePersonText(existingName);
  if (normA.length < 4 || normB.length < 4) return false;
  if (normA === normB) return true;

  const colA = collapseRepeatedLetters(normA);
  const colB = collapseRepeatedLetters(normB);
  if (colA === colB) return true;
  if (colA.length >= 6 && (colB.includes(colA) || colA.includes(colB))) return true;

  const tokensA = colA.split(' ').filter((t) => t.length >= 3);
  const tokensB = colB.split(' ').filter((t) => t.length >= 3);
  if (tokensA.length >= 2 && tokensB.length >= 2) {
    let matched = 0;
    for (const ta of tokensA) {
      if (tokensB.some((tb) => tb === ta || (ta.length >= 4 && tb.startsWith(ta)) || (tb.length >= 4 && ta.startsWith(tb)))) {
        matched++;
      }
    }
    if (matched >= 2) return true;
  }
  return false;
}

/**
 * Normaliza una cédula/documento quitando espacios y pasando a mayúsculas para comparar
 * unicidad dentro de la misma ruta (ej. "324 4659777" coincide con "3244659777").
 */
export function normalizeDocumentKey(raw?: string): string {
  if (!raw) return '';
  return raw.trim().replace(/\s+/g, '').toUpperCase();
}

/**
 * Filtra clientes pertenecientes a una ruta específica.
 * Si routeId está vacío o es 'ALL', devuelve la lista completa.
 */
export function scopeCustomersByRoute(
  allCustomers: Customer[],
  routeId?: string,
  fallbackRouteId?: string
): Customer[] {
  const cleanRoute = (routeId || '').trim();
  if (!cleanRoute || cleanRoute === 'ALL') return allCustomers;
  return allCustomers.filter((c) => (c.routeId || fallbackRouteId || '') === cleanRoute);
}

/**
 * Detecta posibles clientes duplicados (activos o archivados) por cédula, teléfono o nombre similar.
 */
export function findPotentialDuplicateCustomers(
  allCustomers: Customer[],
  candidate: {
    fullName?: string;
    documentNumber?: string;
    phone?: string;
    whatsappPhone?: string;
  },
  excludeCustomerId?: string
): DuplicateCustomerMatch[] {
  const candDoc = normalizeDigits(candidate.documentNumber);
  const candName = (candidate.fullName || '').trim();
  const candPhones = [candidate.phone, candidate.whatsappPhone].filter(Boolean);

  if (candDoc.length < 5 && candName.length < 4 && candPhones.every((p) => normalizeDigits(p).length < 7)) {
    return [];
  }

  const matches: DuplicateCustomerMatch[] = [];

  for (const existing of allCustomers) {
    if (!existing || existing.id === excludeCustomerId) continue;

    const reasons: Array<'CÉDULA' | 'TELÉFONO' | 'NOMBRE SIMILAR'> = [];
    let score = 0;

    const exDoc = normalizeDigits(existing.documentNumber);
    if (candDoc.length >= 5 && exDoc.length >= 5 && candDoc === exDoc) {
      reasons.push('CÉDULA');
      score += 100;
    }

    const phoneHit = candPhones.some(
      (p) => phonesMatch(p, existing.phone) || phonesMatch(p, existing.whatsappPhone)
    );
    if (phoneHit) {
      reasons.push('TELÉFONO');
      score += 80;
    }

    if (candName.length >= 4 && namesLookSimilar(candName, existing.fullName || '')) {
      reasons.push('NOMBRE SIMILAR');
      score += 50;
    }

    if (reasons.length > 0) {
      matches.push({
        customer: existing,
        reasons,
        score,
        isArchived: existing.status === 'INACTIVE',
      });
    }
  }

  return matches.sort((a, b) => b.score - a.score).slice(0, 4);
}
