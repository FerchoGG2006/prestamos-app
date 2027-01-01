import { Route, User } from '../domain/types';

export type ActiveViewRole = 'COBRADOR' | 'ADMIN';

/**
 * Determina la ruta efectiva mostrada en pantalla.
 * - Un usuario con rol real COBRADOR/COLLECTOR siempre permanece amarrado a su ruta asignada.
 * - Un ADMIN/SUPER_ADMIN real en vista previa de Cobrador respeta la ruta seleccionada (`selectedRouteId`)
 *   para poder inspeccionar y operar cualquier ruta sin cerrar sesión.
 */
export function resolveEffectiveRouteFilter(params: {
  activeViewRole: ActiveViewRole;
  isRealAdmin: boolean;
  selectedRouteId: string;
  currentUser?: Pick<User, 'id' | 'routeId' | 'assignedRouteIds'> | null;
  routes: Array<Pick<Route, 'id' | 'collectorId'>>;
}): string {
  const { activeViewRole, isRealAdmin, selectedRouteId, currentUser, routes } = params;
  if (activeViewRole === 'COBRADOR') {
    const cleanSelected = (selectedRouteId || '').trim();
    if (isRealAdmin && cleanSelected && cleanSelected !== 'ALL') {
      const routeExists = routes.length === 0 || routes.some((r) => r.id === cleanSelected);
      if (routeExists) return cleanSelected;
    }
    return (
      currentUser?.routeId ||
      currentUser?.assignedRouteIds?.[0] ||
      routes.find((r) => r.collectorId === currentUser?.id)?.id ||
      routes[0]?.id ||
      ''
    );
  }
  return selectedRouteId;
}

export type RoleToggleResolution =
  | {
      kind: 'SWITCH';
      nextRole: ActiveViewRole;
      nextRouteId: string;
    }
  | {
      kind: 'OPEN_ROUTE_PICKER';
    };

/**
 * Resuelve la transición al alternar entre vista Admin y vista Cobrador para un ADMIN/SUPER_ADMIN real.
 * - ADMIN -> COBRADOR con ruta específica seleccionada: conserva exactamente esa ruta.
 * - ADMIN -> COBRADOR desde 'ALL' con 1 ruta activa: entra directo a esa ruta.
 * - ADMIN -> COBRADOR desde 'ALL' con múltiples rutas activas: abre el selector para elegir la ruta.
 * - COBRADOR -> ADMIN: regresa a vista Admin conservando la ruta que estaba inspeccionando.
 */
export function resolveAdminRoleToggle(params: {
  currentViewRole: ActiveViewRole;
  selectedRouteId: string;
  routes: Array<Pick<Route, 'id' | 'isActive'>>;
}): RoleToggleResolution {
  const { currentViewRole, selectedRouteId, routes } = params;
  const activeRoutes = routes.filter((r) => r.isActive !== false);
  const cleanSelected = (selectedRouteId || '').trim();

  if (currentViewRole === 'ADMIN') {
    const hasValidSelectedRoute =
      Boolean(cleanSelected) &&
      cleanSelected !== 'ALL' &&
      (activeRoutes.length === 0 || activeRoutes.some((r) => r.id === cleanSelected));

    if (hasValidSelectedRoute) {
      return {
        kind: 'SWITCH',
        nextRole: 'COBRADOR',
        nextRouteId: cleanSelected,
      };
    }

    if (activeRoutes.length === 1) {
      return {
        kind: 'SWITCH',
        nextRole: 'COBRADOR',
        nextRouteId: activeRoutes[0].id,
      };
    }

    if (activeRoutes.length > 1) {
      return {
        kind: 'OPEN_ROUTE_PICKER',
      };
    }

    return {
      kind: 'SWITCH',
      nextRole: 'COBRADOR',
      nextRouteId: routes[0]?.id || '',
    };
  }

  return {
    kind: 'SWITCH',
    nextRole: 'ADMIN',
    nextRouteId: cleanSelected || 'ALL',
  };
}
