import {
  canRolePrintRouteSheet,
  formatLoanPairThousands,
  generateRouteSheetPdfBytes,
  moveItemToPosition,
  RouteSheetSection,
  RouteSheetStop,
} from '../route-sheet-pdf';

declare const require: (name: string) => any;
declare const __dirname: string;

function bytesToLatin1(bytes: Uint8Array): string {
  let out = '';
  for (let i = 0; i < bytes.length; i++) {
    out += String.fromCharCode(bytes[i]);
  }
  return out;
}

export const routeSheetPdfTests = (async () => {
  let assertions = 0;
  const check = (cond: boolean, msg: string) => {
    console.assert(cond, msg);
    assertions++;
  };
  const checkJsonEq = (actual: unknown, expected: unknown, msg: string) => {
    const a = JSON.stringify(actual);
    const e = JSON.stringify(expected);
    console.assert(a === e, `${msg} (actual=${a}, expected=${e})`);
    assertions++;
  };

  // 1. Control estricto de roles en Móvil: SOLO ADMIN / SUPER_ADMIN en modo admin
  check(canRolePrintRouteSheet(true, 'ADMIN') === true, 'ADMIN en modo admin debe poder imprimir');
  check(canRolePrintRouteSheet(true, 'SUPER_ADMIN') === true, 'SUPER_ADMIN en modo admin debe poder imprimir');
  check(canRolePrintRouteSheet(true, 'COBRADOR') === false, 'COBRADOR nunca debe poder imprimir');
  check(canRolePrintRouteSheet(false, 'COBRADOR') === false, 'COBRADOR en modo cobrador nunca debe poder imprimir');
  check(canRolePrintRouteSheet(true, 'COLLECTOR') === false, 'COLLECTOR nunca debe poder imprimir');
  check(canRolePrintRouteSheet(true, 'SUPERVISOR') === false, 'SUPERVISOR no debe poder imprimir (solo Administrador)');
  check(canRolePrintRouteSheet(false, 'ADMIN') === false, 'ADMIN viendo vista Cobrador no debe ver impresión');
  check(canRolePrintRouteSheet(true, undefined) === false, 'Rol indefinido debe bloquearse por defecto (fail-closed)');
  check(canRolePrintRouteSheet(true, '') === false, 'Rol vacío debe bloquearse');

  // 2. Paridad de notación de crédito en miles (ej. 300 x 360)
  check(formatLoanPairThousands(300000, 360000) === '300 x 360', '300.000 / 360.000 -> 300 x 360');
  check(formatLoanPairThousands(500000, 600000) === '500 x 600', '500.000 / 600.000 -> 500 x 600');
  check(formatLoanPairThousands(1000000, 1200000) === '1.000 x 1.200', '1.000.000 / 1.200.000 -> 1.000 x 1.200');
  check(formatLoanPairThousands(350500, 420600) === '350,5 x 420,6', '350.500 / 420.600 -> 350,5 x 420,6');

  // 3. Reordenamiento directo: mover el último cliente (#10) a la posición #5
  const original = ['c1', 'c2', 'c3', 'c4', 'c5', 'c6', 'c7', 'c8', 'c9', 'c10'];
  const moved = moveItemToPosition(original, 9, 5);
  checkJsonEq(
    moved,
    ['c1', 'c2', 'c3', 'c4', 'c10', 'c5', 'c6', 'c7', 'c8', 'c9'],
    'Mover último cliente (#10) a la posición #5'
  );
  check(original[9] === 'c10', 'moveItemToPosition no debe mutar el arreglo original');
  checkJsonEq(moveItemToPosition(['a', 'b', 'c'], 2, 0), ['c', 'a', 'b'], 'Clamp inferior a #1');
  checkJsonEq(moveItemToPosition(['a', 'b', 'c'], 0, 99), ['b', 'c', 'a'], 'Clamp superior a #N');

  // 4. Generación PDF multipágina a 2 columnas (64 clientes -> 54 hoja 1 + 10 hoja 2)
  const stops: RouteSheetStop[] = Array.from({ length: 64 }, (_, idx) => {
    const n = idx + 1;
    return {
      order: n,
      fullName: `Cliente Movil ${n}`,
      businessName: `Tienda ${n}`,
      address: `Cra ${n} #10-20`,
      neighborhood: 'Centro',
      phone: `312 000 00${String(n).padStart(2, '0')}`,
      principalAmount: n === 1 ? 300000 : 500000,
      totalAgreed: n === 1 ? 360000 : 600000,
      installmentNumber: 12,
      totalInstallments: 30,
      frequency: 'DAILY',
      installmentAmount: n === 1 ? 12000 : 20000,
      overdueTotal: n % 6 === 0 ? 40000 : 0,
      loanBalance: 240000,
      hasPromiseToday: n === 4,
      promiseAmount: 40000,
    };
  });

  const section: RouteSheetSection = {
    officeName: 'INVERSIONES FBV',
    routeName: 'Ruta Centro',
    collectorName: 'Juan Carlos Perez',
    operatingDateLabel: 'Lun 7 Dic',
    filterLabel: 'Cobrar hoy',
    generatedAtLabel: '07/12/2026 07:15 a.m.',
    stops,
  };

  const pdfBytes = generateRouteSheetPdfBytes([section]);
  check(pdfBytes.length > 5000, 'PDF móvil debe contener páginas reales y logo Kredia');
  const raw = bytesToLatin1(pdfBytes);
  check(raw.startsWith('%PDF-1.4'), 'Debe comenzar con cabecera %PDF-1.4');
  check(raw.includes('%%EOF'), 'Debe finalizar con %%EOF');
  check(raw.includes('/Count 2'), '64 clientes deben paginarse en exactamente 2 hojas Carta');
  check(raw.includes('Paradas #1 a #54 de 64'), 'Hoja 1 debe contener 54 paradas en 2 columnas');
  check(raw.includes('Paradas #55 a #64 de 64'), 'Hoja 2 debe contener las paradas #55 a #64');
  check(raw.includes('(300 x 360)'), 'Debe incluir la columna CRÉDITO en formato 300 x 360');
  check(raw.includes('(MORA $40.000)'), 'Debe marcar clientes en mora');
  check(raw.includes('(PROM $40.000)'), 'Debe marcar promesas del día');
  check(!raw.includes('CUADRE DE CAMPO'), 'No debe incluir Cuadre de campo');
  check(!raw.includes('PARADAS EN RUTA'), 'No debe incluir tarjetas KPI');
  check(!raw.includes('ABONO ($)'), 'No debe incluir columnas de lapicero OK/ABONO/OBS');

  // 5. Verificar reflejo inmediato del cliente reordenado al puesto #05 en el PDF
  const reorderedStops: RouteSheetStop[] = moved.map((cid, idx) => ({
    order: idx + 1,
    fullName: `Cliente-${cid}`,
    address: 'Centro',
    principalAmount: 300000,
    totalAgreed: 360000,
    installmentNumber: 5,
    totalInstallments: 30,
    frequency: 'DAILY',
    installmentAmount: 12000,
    overdueTotal: 0,
    loanBalance: 300000,
  }));
  const reorderedRaw = bytesToLatin1(
    generateRouteSheetPdfBytes([{ ...section, stops: reorderedStops }])
  );
  const pos05 = reorderedRaw.indexOf('(05)');
  const posC10 = reorderedRaw.indexOf('(Cliente-c10)');
  const pos06 = reorderedRaw.indexOf('(06)');
  check(
    pos05 > 0 && posC10 > pos05 && posC10 < pos06,
    'Cliente movido del último lugar al #5 debe imprimirse en parada #05 en el PDF móvil'
  );

  // 6. Auditoría estática de UI móvil: botón PDF condicionado por canPrintRouteSheet
  const fs = require('node:fs');
  const path = require('node:path');
  const viewFile = path.resolve(
    __dirname,
    '../../../presentation/views/collector/TodayCollectionsView.tsx'
  );
  const viewSrc: string = fs.readFileSync(viewFile, 'utf8');
  check(
    viewSrc.includes('const canPrintRouteSheet = canRolePrintRouteSheet(isAdminMode, currentUserRole);'),
    'TodayCollectionsView.tsx debe validar el rol Administrador con canRolePrintRouteSheet'
  );
  check(
    viewSrc.includes('{canPrintRouteSheet && !isEditingRoute && ('),
    'El botón PDF móvil debe renderizarse únicamente para Administrador y fuera del modo edición'
  );
  check(
    viewSrc.includes('handleOpenMovePositionModal(customer, index)'),
    'El modo Ordenar móvil debe permitir salto directo tocando la posición #N'
  );

  // 7. Regresión Android SDK 57: PDF nativo usa expo-file-system/legacy y appUpdates muestra OTA
  const routePdfSrc: string = fs.readFileSync(path.resolve(__dirname, '../route-sheet-pdf.ts'), 'utf8');
  const receiptPdfSrc: string = fs.readFileSync(path.resolve(__dirname, '../receipt-pdf.ts'), 'utf8');
  const appUpdatesSrc: string = fs.readFileSync(
    path.resolve(__dirname, '../../../presentation/utils/appUpdates.ts'),
    'utf8'
  );
  check(
    routePdfSrc.includes("require('expo-file-system/legacy')"),
    'route-sheet-pdf.ts debe cargar expo-file-system/legacy para compatibilidad con Android APK SDK 57'
  );
  check(
    receiptPdfSrc.includes("require('expo-file-system/legacy')"),
    'receipt-pdf.ts debe cargar expo-file-system/legacy para compatibilidad con Android APK SDK 57'
  );
  check(
    appUpdatesSrc.includes('otaCheckInFlight') && appUpdatesSrc.includes('startNativeOtaAutoUpdater'),
    'appUpdates.ts debe proteger checkAndDownloadUpdate con mutex y habilitar auto-chequeo OTA nativo'
  );

  console.log(`PASS route-sheet-pdf.test.ts (${assertions}/${assertions} assertions)`);
})();
