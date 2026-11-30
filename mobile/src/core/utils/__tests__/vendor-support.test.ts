import {
  VENDOR_WHATSAPP_PHONE,
  VENDOR_WHATSAPP_DISPLAY,
  buildVendorAccessRequestUrl,
  buildVendorPasswordSupportUrl,
  shouldShowNewOfficeWelcomeBanner,
} from '../vendor-support';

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

export const vendorSupportTests = Promise.resolve().then(() => {
  assertEqual(VENDOR_WHATSAPP_PHONE, '573005390069', 'Official WhatsApp phone');
  assertEqual(VENDOR_WHATSAPP_DISPLAY, '+57 300 539 0069', 'Formatted WhatsApp phone');

  const accessUrl = buildVendorAccessRequestUrl();
  assertOk(accessUrl.startsWith('https://wa.me/573005390069?text='), 'Access request URL uses official number');
  assertOk(accessUrl.includes('Kredia'), 'Access request URL mentions Kredia');

  const supportUrl = buildVendorPasswordSupportUrl('admin_fbv');
  assertOk(supportUrl.startsWith('https://wa.me/573005390069?text='), 'Support URL uses official number');
  assertOk(supportUrl.includes('admin_fbv'), 'Support URL includes username');

  assertEqual(
    shouldShowNewOfficeWelcomeBanner({
      userRole: 'ADMIN',
      activeViewRole: 'ADMIN',
      customersCount: 0,
      loansCount: 0,
      dismissed: false,
    }),
    true,
    'Admin on empty undismissed office sees welcome banner'
  );
  assertEqual(
    shouldShowNewOfficeWelcomeBanner({
      userRole: 'COBRADOR',
      activeViewRole: 'COBRADOR',
      customersCount: 0,
      loansCount: 0,
      dismissed: false,
    }),
    false,
    'Collector never sees welcome banner'
  );
  assertEqual(
    shouldShowNewOfficeWelcomeBanner({
      userRole: 'ADMIN',
      activeViewRole: 'ADMIN',
      customersCount: 1,
      loansCount: 0,
      dismissed: false,
    }),
    false,
    'Office with existing customers hides welcome banner'
  );
  assertEqual(
    shouldShowNewOfficeWelcomeBanner({
      userRole: 'ADMIN',
      activeViewRole: 'ADMIN',
      customersCount: 0,
      loansCount: 0,
      dismissed: true,
    }),
    false,
    'Dismissed welcome banner stays hidden'
  );

  console.log('✅ vendor-support.test.ts: ALL PASSED');
});
