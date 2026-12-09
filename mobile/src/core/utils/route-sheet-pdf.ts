import {
  KREDIA_LOGO_JPEG_BASE64,
  KREDIA_LOGO_JPEG_HEIGHT,
  KREDIA_LOGO_JPEG_WIDTH,
} from './kredia-logo-jpeg';
import { UserRole } from '../domain/types';

/**
 * Generador PDF 1.4 multipágina puro (cero dependencias externas) para la Hoja de Ruta
 * Operativa en Kredia Móvil, en paridad visual exacta 1:1 con RouteSheetPdfGenerator.java (Spec 024).
 *
 * Diseño aprobado:
 * - Carta vertical (612 x 792 pt), 2 columnas de clientes por página (27 x 2 = 54 clientes/hoja).
 * - Sin tarjetas KPI, sin columnas de lapicero (OK/ABONO/OBS), sin Cuadre de campo ni cédulas.
 * - 5 sub-columnas por columna: # | CLIENTE / DIRECCIÓN | CRÉDITO (ej. 300 x 360) | CUOTA | SALDO / EST.
 * - En Móvil restringido estrictamente al rol Administrador (ADMIN / SUPER_ADMIN).
 */

export const ROUTE_SHEET_PAGE_W = 612.0;
export const ROUTE_SHEET_PAGE_H = 792.0;
export const ROUTE_SHEET_ROWS_PER_COLUMN = 27;
export const ROUTE_SHEET_STOPS_PER_PAGE = ROUTE_SHEET_ROWS_PER_COLUMN * 2; // 54 clientes por hoja

const MARGIN_X = 16.0;
const GUTTER = 10.0;
const USABLE_W = ROUTE_SHEET_PAGE_W - MARGIN_X * 2.0; // 580 pt
const COL_W = (USABLE_W - GUTTER) / 2.0;              // 285 pt por columna
const LEFT_COL_X = MARGIN_X;                          // 16 pt
const RIGHT_COL_X = MARGIN_X + COL_W + GUTTER;        // 311 pt

const HEADER_TABLE_TOP = 58.0;
const TABLE_HEADER_H = 17.0;
const ROW_H = 24.5;
const FOOTER_LINE_Y = 764.0;

// Anchos internos dentro de cada columna de 285 pt (16 + 122 + 47 + 46 + 54 = 285)
const W_NUM = 16.0;
const W_CLIENT = 122.0;
const W_LOAN = 47.0;
const W_INSTALLMENT = 46.0;
const W_BALANCE = 54.0;

export interface RouteSheetStop {
  order: number;
  fullName: string;
  businessName?: string;
  address?: string;
  neighborhood?: string;
  phone?: string;
  principalAmount: number;
  totalAgreed: number;
  installmentNumber: number;
  totalInstallments: number;
  frequency?: string;
  installmentAmount: number;
  overdueTotal: number;
  loanBalance: number;
  hasPromiseToday?: boolean;
  promiseAmount?: number;
}

export interface RouteSheetSection {
  officeName: string;
  routeName: string;
  collectorName: string;
  operatingDateLabel: string;
  filterLabel: string;
  generatedAtLabel: string;
  stops: RouteSheetStop[];
}

/**
 * Regla estricta de rol en Móvil (Spec 024):
 * SOLO usuarios con rol ADMIN o SUPER_ADMIN operando en modo administrador pueden imprimir la hoja de ruta.
 * COBRADOR, COLLECTOR, SUPERVISOR o vista previa de cobrador (isAdminMode=false) siempre quedan bloqueados.
 */
export function canRolePrintRouteSheet(
  isAdminMode: boolean,
  userRole?: UserRole | string | null
): boolean {
  if (!isAdminMode) return false;
  if (!userRole) return false;
  const normalized = String(userRole).trim().toUpperCase();
  return normalized === 'ADMIN' || normalized === 'SUPER_ADMIN';
}

/**
 * Reubica un elemento desde su índice actual directamente a una posición 1-based (ej. del último al #5),
 * preservando el orden relativo de los demás elementos sin mutar el arreglo original.
 */
export function moveItemToPosition<T>(
  items: readonly T[],
  fromIndex: number,
  targetOneBasedPosition: number
): T[] {
  if (!items || items.length === 0) return [];
  if (fromIndex < 0 || fromIndex >= items.length) return [...items];
  const clampedTarget = Math.max(0, Math.min(items.length - 1, Math.floor(targetOneBasedPosition) - 1));
  if (fromIndex === clampedTarget) return [...items];
  const next = [...items];
  const [moved] = next.splice(fromIndex, 1);
  next.splice(clampedTarget, 0, moved);
  return next;
}

/**
 * Formatea un monto en miles al estilo operativo colombiano:
 * 300000 -> "300", 360000 -> "360", 1000000 -> "1.000", 1200000 -> "1.200", 350500 -> "350,5".
 */
export function formatThousands(amount: number): string {
  if (!Number.isFinite(amount) || amount === 0) return '0';
  const k = Math.round((amount / 1000) * 100) / 100;
  const isWhole = Math.abs(k - Math.round(k)) < 0.001;
  if (isWhole) {
    return formatIntegerWithDots(Math.round(k));
  }
  const intPart = Math.trunc(k);
  const decRaw = Math.abs(k - intPart)
    .toFixed(2)
    .slice(2)
    .replace(/0+$/, '');
  const sign = k < 0 && intPart === 0 ? '-' : '';
  return decRaw ? `${sign}${formatIntegerWithDots(intPart)},${decRaw}` : `${sign}${formatIntegerWithDots(intPart)}`;
}

/**
 * Formatea el par capital prestado x total pactado en miles (ej. "300 x 360").
 */
export function formatLoanPairThousands(principalAmount: number, totalAgreed: number): string {
  return `${formatThousands(principalAmount)} x ${formatThousands(totalAgreed)}`;
}

export function formatRouteFrequencyLabel(rawFrequency?: string): string {
  if (!rawFrequency || !rawFrequency.trim()) return 'Diario';
  const f = rawFrequency.trim().toUpperCase();
  if (f.startsWith('DAI') || f.startsWith('DIA')) return 'Diario';
  if (f.startsWith('WEE') || f.startsWith('SEM')) return 'Semanal';
  if (f.startsWith('BIW') || f.startsWith('QUI')) return 'Quincenal';
  if (f.startsWith('MON') || f.startsWith('MEN')) return 'Mensual';
  if (f.startsWith('FIX') || f.startsWith('FEC')) return 'Fecha Fija';
  return rawFrequency.trim();
}

function formatIntegerWithDots(n: number): string {
  const neg = n < 0 ? '-' : '';
  const digits = String(Math.abs(Math.round(n)));
  return neg + digits.replace(/\B(?=(\d{3})+(?!\d))/g, '.');
}

function formatCop(amount: number): string {
  return `$ ${formatIntegerWithDots(Number.isFinite(amount) ? Math.round(amount) : 0)}`;
}

function formatCopCompact(amount: number): string {
  return `$${formatIntegerWithDots(Number.isFinite(amount) ? Math.round(amount) : 0)}`;
}

function decodeBase64ToBytes(b64: string): Uint8Array {
  const gBuf = (globalThis as any).Buffer;
  if (gBuf && typeof gBuf.from === 'function') {
    return new Uint8Array(gBuf.from(b64, 'base64'));
  }
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) {
    out[i] = bin.charCodeAt(i);
  }
  return out;
}

function encodeBytesToBase64(bytes: Uint8Array): string {
  const gBuf = (globalThis as any).Buffer;
  if (gBuf && typeof gBuf.from === 'function') {
    return gBuf.from(bytes).toString('base64');
  }
  let bin = '';
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    bin += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(bin);
}

function stringToAsciiBytes(str: string): Uint8Array {
  const out = new Uint8Array(str.length);
  for (let i = 0; i < str.length; i++) {
    out[i] = str.charCodeAt(i) & 0xff;
  }
  return out;
}

function concatBytes(parts: Uint8Array[]): Uint8Array {
  const total = parts.reduce((sum, p) => sum + p.length, 0);
  const out = new Uint8Array(total);
  let offset = 0;
  for (const p of parts) {
    out.set(p, offset);
    offset += p.length;
  }
  return out;
}

function encodePdfText(raw: string): string {
  const normalized = (raw || '')
    .replace(/[\u2013\u2014]/g, '-')
    .replace(/[\u2018\u2019]/g, "'")
    .replace(/[\u201C\u201D]/g, '"')
    .replace(/[\u00A0\u202F]/g, ' ')
    .replace(/\u2022/g, '\u00B7');

  let out = '';
  for (let i = 0; i < normalized.length; i++) {
    const code = normalized.charCodeAt(i);
    if (code === 0x28 || code === 0x29 || code === 0x5c) {
      out += '\\' + normalized[i];
    } else if (code >= 0x20 && code <= 0x7e) {
      out += normalized[i];
    } else if (code >= 0xa0 && code <= 0xff) {
      out += '\\' + code.toString(8).padStart(3, '0');
    } else {
      out += ' ';
    }
  }
  return out;
}

function approxTextWidth(text: string, fontSize: number, bold = false): number {
  if (!text) return 0;
  let units = 0;
  for (let i = 0; i < text.length; i++) {
    const ch = text[i];
    if ("ilI1.,:;|!· '".includes(ch)) units += 0.28;
    else if ('mwMW@%'.includes(ch)) units += 0.85;
    else if (ch >= 'A' && ch <= 'Z') units += 0.68;
    else if (ch >= '0' && ch <= '9') units += 0.56;
    else units += 0.53;
  }
  return units * fontSize * (bold ? 1.04 : 1.0);
}

function truncateText(text: string, maxW: number, fontSize: number, bold = false): string {
  if (!text) return '';
  if (approxTextWidth(text, fontSize, bold) <= maxW) return text;
  const ellipsis = '...';
  let out = '';
  for (let i = 0; i < text.length; i++) {
    const next = out + text[i];
    if (approxTextWidth(next + ellipsis, fontSize, bold) > maxW) {
      break;
    }
    out = next;
  }
  return out.trim() + ellipsis;
}

function joinNonBlank(delimiter: string, ...parts: Array<string | undefined | null>): string {
  return parts
    .map((p) => (p || '').trim())
    .filter((p) => p.length > 0)
    .join(delimiter);
}

function fmt(v: number): string {
  return v.toFixed(2);
}

function drawText(
  ops: string[],
  text: string,
  x: number,
  pdfY: number,
  size: number,
  bold: boolean,
  r: number,
  g: number,
  b: number
): void {
  ops.push(
    `BT\n/${bold ? 'F2' : 'F1'} ${size.toFixed(1)} Tf\n${r.toFixed(3)} ${g.toFixed(3)} ${b.toFixed(3)} rg\n1 0 0 1 ${fmt(x)} ${fmt(pdfY)} Tm\n(${encodePdfText(text)}) Tj\nET\n`
  );
}

function drawRightText(
  ops: string[],
  text: string,
  rightX: number,
  pdfY: number,
  size: number,
  bold: boolean,
  r: number,
  g: number,
  b: number
): void {
  const w = approxTextWidth(text, size, bold);
  drawText(ops, text, rightX - w, pdfY, size, bold, r, g, b);
}

function drawCenteredInBox(
  ops: string[],
  text: string,
  boxX: number,
  boxW: number,
  pdfY: number,
  size: number,
  bold: boolean,
  r: number,
  g: number,
  b: number
): void {
  const w = approxTextWidth(text, size, bold);
  const x = boxX + Math.max(0, (boxW - w) / 2.0);
  drawText(ops, text, x, pdfY, size, bold, r, g, b);
}

function drawCompactHeader(
  ops: string[],
  sec: RouteSheetSection,
  isFirstPageOfSection: boolean,
  hasLogo: boolean
): void {
  ops.push(`0.020 0.588 0.412 rg\n${fmt(MARGIN_X)} ${fmt(ROUTE_SHEET_PAGE_H - 18.0)} ${fmt(USABLE_W)} 2.5 re f\n`);

  const office = (sec.officeName || '').trim().toUpperCase() || 'KREDIA';
  const titleSuffix = isFirstPageOfSection ? 'HOJA DE RUTA' : 'HOJA DE RUTA (CONT.)';
  drawText(
    ops,
    truncateText(`${office}  ·  ${titleSuffix}`, 430.0, 11.2, true),
    MARGIN_X,
    ROUTE_SHEET_PAGE_H - 33.5,
    11.2,
    true,
    0.06,
    0.09,
    0.16
  );

  const route = (sec.routeName || '').trim() || 'Ruta General';
  const collector = (sec.collectorName || '').trim() || 'Sin asignar';
  const dateLbl = (sec.operatingDateLabel || '').trim();
  let meta = `Ruta: ${route}   ·   Cobrador: ${collector}`;
  if (dateLbl) meta += `   ·   Jornada: ${dateLbl}`;
  drawText(
    ops,
    truncateText(meta, 420.0, 7.8, false),
    MARGIN_X,
    ROUTE_SHEET_PAGE_H - 46.0,
    7.8,
    false,
    0.24,
    0.3,
    0.38
  );

  const rightEdge = MARGIN_X + USABLE_W;
  if (hasLogo) {
    const logoW = 66.0;
    const logoH = logoW * (KREDIA_LOGO_JPEG_HEIGHT / KREDIA_LOGO_JPEG_WIDTH);
    const logoX = rightEdge - logoW;
    const logoTopY = 22.0;
    ops.push(
      `q\n${fmt(logoW)} 0 0 ${fmt(logoH)} ${fmt(logoX)} ${fmt(ROUTE_SHEET_PAGE_H - (logoTopY + logoH))} cm\n/Im1 Do\nQ\n`
    );
  } else {
    drawRightText(ops, 'Kredia', rightEdge, ROUTE_SHEET_PAGE_H - 34.0, 12.0, true, 0.06, 0.09, 0.16);
  }

  const rightMeta = joinNonBlank('  ·  ', sec.filterLabel, sec.generatedAtLabel);
  if (rightMeta) {
    drawRightText(
      ops,
      truncateText(rightMeta, 155.0, 6.7, false),
      rightEdge,
      ROUTE_SHEET_PAGE_H - 46.0,
      6.7,
      false,
      0.42,
      0.47,
      0.54
    );
  }

  ops.push(
    `0.78 0.82 0.87 RG 0.6 w\n${fmt(MARGIN_X)} ${fmt(ROUTE_SHEET_PAGE_H - 52.0)} m ${fmt(rightEdge)} ${fmt(ROUTE_SHEET_PAGE_H - 52.0)} l S\n`
  );
}

function drawColumnTableHeader(ops: string[], colX: number, topY: number): void {
  const bottomPdfY = ROUTE_SHEET_PAGE_H - (topY + TABLE_HEADER_H);
  const colRight = colX + COL_W;
  const x1 = colX + W_NUM;
  const x2 = x1 + W_CLIENT;
  const x3 = x2 + W_LOAN;
  const x4 = x3 + W_INSTALLMENT;

  ops.push(
    `0.929 0.949 0.969 rg\n0.20 0.25 0.33 RG 0.7 w\n${fmt(colX)} ${fmt(bottomPdfY)} ${fmt(COL_W)} ${fmt(TABLE_HEADER_H)} re B\n`
  );
  ops.push(
    `0.06 0.09 0.16 RG 1.2 w\n${fmt(colX)} ${fmt(ROUTE_SHEET_PAGE_H - topY)} m ${fmt(colRight)} ${fmt(ROUTE_SHEET_PAGE_H - topY)} l S\n`
  );
  ops.push('0.75 0.80 0.86 RG 0.4 w\n');
  for (const cx of [x1, x2, x3, x4]) {
    ops.push(`${fmt(cx)} ${fmt(ROUTE_SHEET_PAGE_H - topY)} m ${fmt(cx)} ${fmt(bottomPdfY)} l S\n`);
  }

  const ty = ROUTE_SHEET_PAGE_H - (topY + 11.4);
  drawCenteredInBox(ops, '#', colX, W_NUM, ty, 6.3, true, 0.06, 0.09, 0.16);
  drawText(ops, 'CLIENTE / DIRECCIÓN', x1 + 3.0, ty, 6.3, true, 0.06, 0.09, 0.16);
  drawCenteredInBox(ops, 'CRÉDITO', x2, W_LOAN, ty, 6.3, true, 0.06, 0.09, 0.16);
  drawRightText(ops, 'CUOTA', x4 - 2.5, ty, 6.3, true, 0.06, 0.09, 0.16);
  drawRightText(ops, 'SALDO / EST.', colRight - 2.5, ty, 6.3, true, 0.06, 0.09, 0.16);
}

function drawCompactStopRow(
  ops: string[],
  colX: number,
  st: RouteSheetStop,
  topY: number,
  zebra: boolean
): void {
  const bottomPdfY = ROUTE_SHEET_PAGE_H - (topY + ROW_H);
  const colRight = colX + COL_W;
  const x1 = colX + W_NUM;
  const x2 = x1 + W_CLIENT;
  const x3 = x2 + W_LOAN;
  const x4 = x3 + W_INSTALLMENT;

  const hasOverdue = (st.overdueTotal || 0) > 0;
  if (hasOverdue) {
    ops.push(`0.996 0.965 0.965 rg\n${fmt(colX)} ${fmt(bottomPdfY)} ${fmt(COL_W)} ${fmt(ROW_H)} re f\n`);
  } else if (zebra) {
    ops.push(`0.976 0.984 0.992 rg\n${fmt(colX)} ${fmt(bottomPdfY)} ${fmt(COL_W)} ${fmt(ROW_H)} re f\n`);
  }

  ops.push(
    `0.78 0.82 0.87 RG 0.45 w\n${fmt(colX)} ${fmt(bottomPdfY)} m ${fmt(colRight)} ${fmt(bottomPdfY)} l S\n`
  );
  ops.push(
    `0.72 0.77 0.83 RG 0.45 w\n${fmt(colX)} ${fmt(ROUTE_SHEET_PAGE_H - topY)} m ${fmt(colX)} ${fmt(bottomPdfY)} l S\n${fmt(colRight)} ${fmt(ROUTE_SHEET_PAGE_H - topY)} m ${fmt(colRight)} ${fmt(bottomPdfY)} l S\n`
  );
  ops.push('0.88 0.91 0.94 RG 0.35 w\n');
  for (const cx of [x1, x2, x3, x4]) {
    ops.push(`${fmt(cx)} ${fmt(ROUTE_SHEET_PAGE_H - topY)} m ${fmt(cx)} ${fmt(bottomPdfY)} l S\n`);
  }

  if (hasOverdue) {
    ops.push(`0.725 0.110 0.110 rg\n${fmt(colX)} ${fmt(bottomPdfY)} 2.0 ${fmt(ROW_H)} re f\n`);
  }

  const line1Y = ROUTE_SHEET_PAGE_H - (topY + 9.8);
  const line2Y = ROUTE_SHEET_PAGE_H - (topY + 19.6);

  // 1) # Orden
  const ordVal = Math.max(1, Math.floor(st.order || 1));
  const ordLabel = ordVal >= 100 ? String(ordVal) : String(ordVal).padStart(2, '0');
  const ordSize = ordVal >= 100 ? 6.0 : 6.8;
  drawCenteredInBox(ops, ordLabel, colX + 1.0, W_NUM - 1.0, ROUTE_SHEET_PAGE_H - (topY + 14.8), ordSize, true, 0.15, 0.21, 0.3);

  // 2) Cliente + Negocio / Dirección + Barrio + Tel (sin cédula)
  const title = joinNonBlank(' · ', st.fullName, st.businessName);
  drawText(ops, truncateText(title, W_CLIENT - 5.0, 6.9, true), x1 + 3.0, line1Y, 6.9, true, 0.06, 0.09, 0.16);

  const sub = joinNonBlank(' · ', st.address, st.neighborhood, st.phone);
  if (sub) {
    drawText(ops, truncateText(sub, W_CLIENT - 5.0, 5.7, false), x1 + 3.0, line2Y, 5.7, false, 0.35, 0.41, 0.5);
  }

  // 3) CRÉDITO: monto prestado x total pactado (ej. "300 x 360") + frecuencia
  const loanPair = formatLoanPairThousands(st.principalAmount, st.totalAgreed);
  const loanFontSize = approxTextWidth(loanPair, 6.5, true) <= W_LOAN - 3.0 ? 6.5 : 5.8;
  drawCenteredInBox(ops, loanPair, x2, W_LOAN, line1Y, loanFontSize, true, 0.12, 0.16, 0.24);
  drawCenteredInBox(ops, formatRouteFrequencyLabel(st.frequency), x2, W_LOAN, line2Y, 5.6, false, 0.42, 0.47, 0.54);

  // 4) CUOTA + progreso
  drawRightText(ops, formatCop(st.installmentAmount), x4 - 2.5, line1Y, 6.9, true, 0.06, 0.09, 0.16);
  const ctaInfo =
    st.totalInstallments > 0
      ? `Cta ${st.installmentNumber}/${st.totalInstallments}`
      : `Cta #${st.installmentNumber}`;
  drawRightText(ops, truncateText(ctaInfo, W_INSTALLMENT - 4.0, 5.6, false), x4 - 2.5, line2Y, 5.6, false, 0.4, 0.46, 0.54);

  // 5) SALDO + Estado
  drawRightText(ops, formatCop(st.loanBalance), colRight - 2.5, line1Y, 6.9, true, 0.06, 0.09, 0.16);
  if (hasOverdue) {
    const moraTag = `MORA ${formatCopCompact(st.overdueTotal)}`;
    const moraSize = approxTextWidth(moraTag, 5.6, true) <= W_BALANCE - 4.0 ? 5.6 : 5.1;
    drawRightText(ops, moraTag, colRight - 2.5, line2Y, moraSize, true, 0.725, 0.11, 0.11);
  } else if (st.hasPromiseToday) {
    const promAmt = (st.promiseAmount || 0) > 0 ? st.promiseAmount! : st.installmentAmount;
    const promTag = `PROM ${formatCopCompact(promAmt)}`;
    const promSize = approxTextWidth(promTag, 5.6, true) <= W_BALANCE - 4.0 ? 5.6 : 5.1;
    drawRightText(ops, promTag, colRight - 2.5, line2Y, promSize, true, 0.573, 0.251, 0.055);
  } else {
    drawRightText(ops, 'Al día', colRight - 2.5, line2Y, 5.7, false, 0.016, 0.471, 0.341);
  }
}

function drawFooter(
  ops: string[],
  pageNum: number,
  totalPages: number,
  fromOrder: number,
  toOrder: number,
  totalStops: number
): void {
  const rightEdge = MARGIN_X + USABLE_W;
  ops.push(
    `0.82 0.85 0.89 RG 0.5 w\n${fmt(MARGIN_X)} ${fmt(ROUTE_SHEET_PAGE_H - FOOTER_LINE_Y)} m ${fmt(rightEdge)} ${fmt(ROUTE_SHEET_PAGE_H - FOOTER_LINE_Y)} l S\n`
  );
  const fy = ROUTE_SHEET_PAGE_H - (FOOTER_LINE_Y + 11.0);
  const rangeText =
    totalStops > 0 ? `Paradas #${fromOrder} a #${toOrder} de ${totalStops}` : 'Sin paradas';
  drawText(
    ops,
    `Kredia · Hoja de Ruta · ${rangeText} · Crédito en miles (ej. 300 x 360 = $300k para $360k)`,
    MARGIN_X,
    fy,
    6.4,
    false,
    0.45,
    0.5,
    0.58
  );
  drawRightText(ops, `Página ${pageNum} de ${totalPages}`, rightEdge, fy, 7.1, true, 0.2, 0.25, 0.33);
}

/**
 * Genera el binario PDF 1.4 multipágina para una o varias rutas (cada ruta inicia en página nueva).
 */
export function generateRouteSheetPdfBytes(sections: RouteSheetSection[]): Uint8Array {
  if (!sections || sections.length === 0) {
    throw new Error('Se requiere al menos una sección de ruta para generar el PDF.');
  }

  interface PlannedPage {
    section: RouteSheetSection;
    leftStops: RouteSheetStop[];
    rightStops: RouteSheetStop[];
    isFirstPageOfSection: boolean;
    fromStopIdx: number;
    toStopIdx: number;
    totalStopsInSection: number;
  }

  const planned: PlannedPage[] = [];
  for (const sec of sections) {
    const stops = sec.stops || [];
    if (stops.length === 0) {
      planned.push({
        section: sec,
        leftStops: [],
        rightStops: [],
        isFirstPageOfSection: true,
        fromStopIdx: 0,
        toStopIdx: 0,
        totalStopsInSection: 0,
      });
      continue;
    }
    const secPages = Math.max(1, Math.ceil(stops.length / ROUTE_SHEET_STOPS_PER_PAGE));
    for (let p = 0; p < secPages; p++) {
      const startIdx = p * ROUTE_SHEET_STOPS_PER_PAGE;
      const endIdx = Math.min(stops.length, startIdx + ROUTE_SHEET_STOPS_PER_PAGE);
      const pageStops = stops.slice(startIdx, endIdx);
      const split = Math.min(ROUTE_SHEET_ROWS_PER_COLUMN, pageStops.length);
      planned.push({
        section: sec,
        leftStops: pageStops.slice(0, split),
        rightStops: split < pageStops.length ? pageStops.slice(split) : [],
        isFirstPageOfSection: p === 0,
        fromStopIdx: startIdx + 1,
        toStopIdx: endIdx,
        totalStopsInSection: stops.length,
      });
    }
  }

  const logoBytes = KREDIA_LOGO_JPEG_BASE64 ? decodeBase64ToBytes(KREDIA_LOGO_JPEG_BASE64) : null;
  const hasLogo = Boolean(logoBytes && logoBytes.length > 0);
  const totalPages = planned.length;
  const pageStreams: Uint8Array[] = [];

  for (let i = 0; i < totalPages; i++) {
    const page = planned[i];
    const ops: string[] = [];

    ops.push(`1 1 1 rg\n0 0 ${fmt(ROUTE_SHEET_PAGE_W)} ${fmt(ROUTE_SHEET_PAGE_H)} re f\n`);
    drawCompactHeader(ops, page.section, page.isFirstPageOfSection, hasLogo);

    drawColumnTableHeader(ops, LEFT_COL_X, HEADER_TABLE_TOP);
    let yLeft = HEADER_TABLE_TOP + TABLE_HEADER_H;
    for (let r = 0; r < page.leftStops.length; r++) {
      drawCompactStopRow(ops, LEFT_COL_X, page.leftStops[r], yLeft, r % 2 === 1);
      yLeft += ROW_H;
    }

    const dividerX = MARGIN_X + COL_W + GUTTER / 2.0;
    ops.push(
      `q 0.80 0.84 0.89 RG 0.5 w [2 3] 0 d\n${fmt(dividerX)} ${fmt(ROUTE_SHEET_PAGE_H - HEADER_TABLE_TOP)} m ${fmt(dividerX)} ${fmt(ROUTE_SHEET_PAGE_H - (FOOTER_LINE_Y - 6.0))} l S Q\n`
    );

    if (page.rightStops.length > 0) {
      drawColumnTableHeader(ops, RIGHT_COL_X, HEADER_TABLE_TOP);
      let yRight = HEADER_TABLE_TOP + TABLE_HEADER_H;
      for (let r = 0; r < page.rightStops.length; r++) {
        drawCompactStopRow(ops, RIGHT_COL_X, page.rightStops[r], yRight, r % 2 === 1);
        yRight += ROW_H;
      }
    }

    drawFooter(ops, i + 1, totalPages, page.fromStopIdx, page.toStopIdx, page.totalStopsInSection);
    pageStreams.push(stringToAsciiBytes(ops.join('')));
  }

  return assembleMultiPagePdf(pageStreams, logoBytes);
}

function assembleMultiPagePdf(pageStreams: Uint8Array[], logoBytes: Uint8Array | null): Uint8Array {
  const hasLogo = Boolean(logoBytes && logoBytes.length > 0);
  const firstPageObjId = hasLogo ? 6 : 5;
  const kids = pageStreams.map((_, idx) => `${firstPageObjId + idx * 2} 0 R`).join(' ');

  const objects: Uint8Array[] = [];
  objects.push(stringToAsciiBytes('<< /Type /Catalog /Pages 2 0 R >>'));
  objects.push(stringToAsciiBytes(`<< /Type /Pages /Kids [${kids}] /Count ${pageStreams.length} >>`));
  objects.push(stringToAsciiBytes('<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>'));
  objects.push(stringToAsciiBytes('<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>'));

  if (hasLogo && logoBytes) {
    objects.push(
      concatBytes([
        stringToAsciiBytes(
          `<< /Type /XObject /Subtype /Image /Width ${KREDIA_LOGO_JPEG_WIDTH} /Height ${KREDIA_LOGO_JPEG_HEIGHT} ` +
            `/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${logoBytes.length} >>\nstream\n`
        ),
        logoBytes,
        stringToAsciiBytes('\nendstream'),
      ])
    );
  }

  for (let i = 0; i < pageStreams.length; i++) {
    const contentObjId = firstPageObjId + i * 2 + 1;
    const res = hasLogo
      ? '/Font << /F1 3 0 R /F2 4 0 R >> /XObject << /Im1 5 0 R >>'
      : '/Font << /F1 3 0 R /F2 4 0 R >>';
    objects.push(
      stringToAsciiBytes(
        `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${fmt(ROUTE_SHEET_PAGE_W)} ${fmt(ROUTE_SHEET_PAGE_H)}] ` +
          `/Resources << ${res} >> /Contents ${contentObjId} 0 R >>`
      )
    );
    const stream = pageStreams[i];
    objects.push(
      concatBytes([
        stringToAsciiBytes(`<< /Length ${stream.length} >>\nstream\n`),
        stream,
        stringToAsciiBytes('endstream'),
      ])
    );
  }

  const chunks: Uint8Array[] = [];
  const offsets: number[] = [];
  let totalLen = 0;
  const pushBytes = (b: Uint8Array) => {
    chunks.push(b);
    totalLen += b.length;
  };

  pushBytes(stringToAsciiBytes('%PDF-1.4\n%\xE2\xE3\xCF\xD3\n'));
  for (let i = 0; i < objects.length; i++) {
    offsets.push(totalLen);
    pushBytes(stringToAsciiBytes(`${i + 1} 0 obj\n`));
    pushBytes(objects[i]);
    pushBytes(stringToAsciiBytes('\nendobj\n'));
  }

  const xrefOffset = totalLen;
  let xref = `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`;
  for (const off of offsets) {
    xref += `${String(off).padStart(10, '0')} 00000 n \n`;
  }
  xref += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xrefOffset}\n%%EOF\n`;
  pushBytes(stringToAsciiBytes(xref));

  return concatBytes(chunks);
}

/**
 * Abre, descarga o comparte la Hoja de Ruta PDF en Web/PWA (iPhone Safari / Chrome) y nativo (Android/iOS).
 */
export async function openOrShareRouteSheetPdf(
  sections: RouteSheetSection[],
  fileNameHint: string = 'Hoja-de-Ruta'
): Promise<{ ok: boolean; mode: 'share' | 'open' | 'download' | 'error'; error?: string }> {
  try {
    const pdfBytes = generateRouteSheetPdfBytes(sections);
    const safeSlug = (fileNameHint || 'Hoja-de-Ruta')
      .replace(/[^a-zA-Z0-9_-]+/g, '-')
      .replace(/^-+|-+$/g, '') || 'Hoja-de-Ruta';
    const fileName = `${safeSlug}.pdf`;

    if (typeof window !== 'undefined' && typeof document !== 'undefined') {
      const pdfCopy = new Uint8Array(pdfBytes.byteLength);
      pdfCopy.set(pdfBytes);
      const blob = new Blob([pdfCopy.buffer], { type: 'application/pdf' });

      // En móviles PWA (iOS Safari / Android Chrome) intentar compartir archivo PDF nativo (permite AirPrint / WhatsApp)
      const nav = typeof navigator !== 'undefined' ? (navigator as any) : null;
      if (nav && typeof nav.share === 'function' && typeof File === 'function') {
        try {
          const pdfFile = new File([blob], fileName, { type: 'application/pdf' });
          if (!nav.canShare || nav.canShare({ files: [pdfFile] })) {
            await nav.share({
              title: 'Hoja de Ruta de Cobro',
              files: [pdfFile],
            });
            return { ok: true, mode: 'share' };
          }
        } catch (shareErr: any) {
          if (shareErr?.name === 'AbortError') {
            return { ok: true, mode: 'share' };
          }
          // Continuar con visor/descarga estándar
        }
      }

      const url = URL.createObjectURL(blob);
      const popup = window.open(url, '_blank', 'noopener,noreferrer');
      if (popup) {
        setTimeout(() => URL.revokeObjectURL(url), 60000);
        return { ok: true, mode: 'open' };
      }

      const link = document.createElement('a');
      link.href = url;
      link.download = fileName;
      link.rel = 'noopener noreferrer';
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
      setTimeout(() => URL.revokeObjectURL(url), 30000);
      return { ok: true, mode: 'download' };
    }

    // Native Android / iOS usando expo-file-system/legacy (Expo SDK 57+) + Share / IntentLauncher
    // eslint-disable-next-line @typescript-eslint/no-var-requires
    const { Platform, Share } = require('react-native');
    let FileSystem: any;
    try {
      // eslint-disable-next-line @typescript-eslint/no-var-requires
      FileSystem = require('expo-file-system/legacy');
    } catch {
      // eslint-disable-next-line @typescript-eslint/no-var-requires
      FileSystem = require('expo-file-system');
    }
    const baseDir = FileSystem.cacheDirectory || FileSystem.documentDirectory || '';
    const fileUri = `${baseDir}${fileName}`;
    const base64 = encodeBytesToBase64(pdfBytes);

    await FileSystem.writeAsStringAsync(fileUri, base64, {
      encoding: FileSystem.EncodingType?.Base64 || 'base64',
    });

    if (Platform.OS === 'android') {
      try {
        // eslint-disable-next-line @typescript-eslint/no-var-requires
        const IntentLauncher = require('expo-intent-launcher');
        const contentUri = await FileSystem.getContentUriAsync(fileUri);
        await IntentLauncher.startActivityAsync('android.intent.action.VIEW', {
          data: contentUri,
          type: 'application/pdf',
          flags: 1,
        });
        return { ok: true, mode: 'open' };
      } catch {
        // Fallback a Share nativo
      }
    }

    await Share.share({
      title: fileName,
      url: fileUri,
      message: 'Hoja de Ruta de Cobro Kredia',
    });
    return { ok: true, mode: 'share' };
  } catch (err: any) {
    return {
      ok: false,
      mode: 'error',
      error: err?.message || 'No se pudo generar la Hoja de Ruta PDF.',
    };
  }
}
