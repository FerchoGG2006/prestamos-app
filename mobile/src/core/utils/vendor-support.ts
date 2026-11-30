export const VENDOR_WHATSAPP_PHONE = '573005390069';
export const VENDOR_WHATSAPP_DISPLAY = '+57 300 539 0069';

export function buildVendorAccessRequestUrl(): string {
  const msg =
    'Hola, estoy interesado en adquirir Kredia para mi oficina de cartera. ¿Me puedes brindar información y activar acceso?';
  return `https://wa.me/${VENDOR_WHATSAPP_PHONE}?text=${encodeURIComponent(msg)}`;
}

export function buildVendorPasswordSupportUrl(username?: string): string {
  const cleanUser = (username || '').trim();
  const msg = cleanUser
    ? `Hola, soy administrador de una oficina en Kredia (usuario: ${cleanUser}) y necesito apoyo para restablecer mi contraseña.`
    : 'Hola, soy administrador de una oficina en Kredia y necesito apoyo para restablecer mi contraseña.';
  return `https://wa.me/${VENDOR_WHATSAPP_PHONE}?text=${encodeURIComponent(msg)}`;
}

export interface WelcomeBannerContext {
  userRole?: string | null;
  activeViewRole?: string | null;
  customersCount: number;
  loansCount: number;
  dismissed: boolean;
}

export function shouldShowNewOfficeWelcomeBanner(ctx: WelcomeBannerContext): boolean {
  const isAdminAccount = ctx.userRole === 'ADMIN' || ctx.userRole === 'SUPER_ADMIN';
  const isAdminView = !ctx.activeViewRole || ctx.activeViewRole === 'ADMIN';
  return isAdminAccount && isAdminView && ctx.customersCount === 0 && ctx.loansCount === 0 && !ctx.dismissed;
}
