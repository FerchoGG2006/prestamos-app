import React, { useState, useEffect, useRef } from 'react';
import {
  View,
  Text,
  Modal,
  TouchableOpacity,
  TextInput,
  ScrollView,
  StyleSheet,
  Switch,
  Alert,
  Platform,
  KeyboardAvoidingView,
  Share,
} from 'react-native';
import { OfficeCompanyConfig, Route, User } from '../../core/domain/types';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { getLocalTodayStr } from '../../core/domain/calculator';
import { COLORS, FONT_FAMILY } from '../theme/colors';
import {
  localStore,
  safeStorage,
  DEFAULT_OFFICE_CONFIG,
} from '../../infrastructure/storage/local-store';
import {
  hashPassword,
  isHashedPassword,
  validateSecurePassword,
} from '../../core/utils/security';
import { formatCOP } from '../../core/config/business-rules';
import { checkAllUpdates, getDisplayAppVersion } from '../utils/appUpdates';
import { cloudSyncEngine } from '../../infrastructure/sync/cloud-sync';
import {
  Building2,
  X,
  CheckCircle,
  RotateCcw,
  Eye,
  EyeOff,
  Plus,
  FileText,
  Download,
  Upload,
  HardDrive,
  Briefcase,
  TrendingUp,
  Wallet,
  Landmark,
  Layers,
  Calculator,
  RefreshCw,
  Wifi,
  Smartphone,
} from 'lucide-react-native';

const OFFICE_TABS: Array<{
  key: 'EMPRESA' | 'CAPITAL' | 'CREDITO' | 'PERMISOS' | 'RUTAS' | 'BACKUP';
  label: string;
}> = [
  { key: 'EMPRESA', label: '1. Sede' },
  { key: 'CAPITAL', label: '2. Capital' },
  { key: 'CREDITO', label: '3. Crédito' },
  { key: 'PERMISOS', label: '4. Permisos' },
  { key: 'RUTAS', label: '5. Rutas' },
  { key: 'BACKUP', label: '6. Respaldo' },
];

interface OfficeConfigModalProps {
  visible: boolean;
  onClose: () => void;
  onSuccess: () => void;
  initialTab?: 'EMPRESA' | 'CAPITAL' | 'CREDITO' | 'PERMISOS' | 'RUTAS' | 'BACKUP';
}

export const OfficeConfigModal: React.FC<OfficeConfigModalProps> = ({
  visible,
  onClose,
  onSuccess,
  initialTab,
}) => {
  const insets = useSafeAreaInsets();
  const [activeTab, setActiveTab] = useState<'EMPRESA' | 'CAPITAL' | 'CREDITO' | 'PERMISOS' | 'RUTAS' | 'BACKUP'>('EMPRESA');
  const tabScrollRef = useRef<ScrollView>(null);
  const bodyScrollRef = useRef<ScrollView>(null);
  const tabLayouts = useRef<Record<string, { x: number; width: number }>>({});

  const scrollToTab = (tabKey: string) => {
    const layout = tabLayouts.current[tabKey];
    if (layout && tabScrollRef.current) {
      const targetX = Math.max(0, layout.x - 100);
      tabScrollRef.current.scrollTo({ x: targetX, animated: true });
    }
  };

  const handleSelectTab = (tabKey: 'EMPRESA' | 'CAPITAL' | 'CREDITO' | 'PERMISOS' | 'RUTAS' | 'BACKUP') => {
    setActiveTab(tabKey);
    scrollToTab(tabKey);
    bodyScrollRef.current?.scrollTo({ y: 0, animated: false });
  };
  const [restoreJsonInput, setRestoreJsonInput] = useState('');
  const [isRestoring, setIsRestoring] = useState(false);

  // 1. Datos Empresa
  const [companyName, setCompanyName] = useState('');
  const [taxId, setTaxId] = useState('');
  const [city, setCity] = useState('');
  const [address, setAddress] = useState('');
  const [supportPhone, setSupportPhone] = useState('');
  const [receiptFooterMessage, setReceiptFooterMessage] = useState('');
  const [officeServerUrl, setOfficeServerUrl] = useState('http://192.168.1.10:8765');

  // 2. Políticas de Crédito (Audio 2: opción de cobrar o no papelería)
  const [paperworkFeeEnabled, setPaperworkFeeEnabled] = useState(true);
  const [paperworkRateStr, setPaperworkRateStr] = useState('5000');
  const [defaultInterestRateStr, setDefaultInterestRateStr] = useState('20');
  const [defaultInstallmentsCountStr, setDefaultInstallmentsCountStr] = useState('30');
  const [excludeSundays, setExcludeSundays] = useState(true);
  const [graceDaysStr, setGraceDaysStr] = useState('0');

  // 3. Permisos de Ruta ("Qué cosas sí, qué cosas no")
  const [allowRouteNewLoans, setAllowRouteNewLoans] = useState(true);
  const [allowCollectorExpenses, setAllowCollectorExpenses] = useState(true);
  const [allowRouteReorder, setAllowRouteReorder] = useState(false);
  const [allowPartialPayments, setAllowPartialPayments] = useState(true);
  const [maxNewLoanLimitStr, setMaxNewLoanLimitStr] = useState('500000');

  // 4. Gestión de Rutas y Credenciales (Audio 1: solo visible para el Administrador)
  const [routesList, setRoutesList] = useState<Route[]>([]);
  const [usersList, setUsersList] = useState<User[]>([]);
  const [revealedPasswords, setRevealedPasswords] = useState<Record<string, boolean>>({});
  const [showNewRouteForm, setShowNewRouteForm] = useState(false);
  const [newRouteName, setNewRouteName] = useState('');
  const [newCollectorName, setNewCollectorName] = useState('');
  const [newUsername, setNewUsername] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [newTargetAdminStr, setNewTargetAdminStr] = useState('20000000');
  const [newInitialCashBaseStr, setNewInitialCashBaseStr] = useState('0');
  const [newExpectedCustomersStr, setNewExpectedCustomersStr] = useState('40');

  // Estado dedicado de Administrativo y Base por Ruta (Pestaña 2: CAPITAL)
  const [routeCapitals, setRouteCapitals] = useState<
    Record<string, { targetAdminStr: string; cashBaseStr: string }>
  >({});

  // Credenciales de Administrador editables
  const [adminNameEdit, setAdminNameEdit] = useState('Administración General');
  const [adminUserEdit, setAdminUserEdit] = useState('admin');
  const [adminPassEdit, setAdminPassEdit] = useState('');
  const [showAdminPassEdit, setShowAdminPassEdit] = useState(false);

  // Edición de una ruta existente
  const [editingRouteId, setEditingRouteId] = useState<string | null>(null);
  const [editRouteName, setEditRouteName] = useState('');
  const [editCollectorName, setEditCollectorName] = useState('');
  const [editUsername, setEditUsername] = useState('');
  const [editPassword, setEditPassword] = useState('');
  const [editTargetAdminStr, setEditTargetAdminStr] = useState('0');
  const [editInitialCashBaseStr, setEditInitialCashBaseStr] = useState('0');
  const [editExpectedCustomersStr, setEditExpectedCustomersStr] = useState('40');

  const [isSaving, setIsSaving] = useState(false);
  const [isSavingRouteCreds, setIsSavingRouteCreds] = useState(false);
  const [routeFeedback, setRouteFeedback] = useState<{
    type: 'success' | 'error';
    text: string;
  } | null>(null);

  const notifyUser = (title: string, message: string) => {
    if (Platform.OS === 'web' && typeof window !== 'undefined' && typeof window.alert === 'function') {
      window.alert(`${title}\n\n${message}`);
    } else {
      Alert.alert(title, message);
    }
  };

  const hydrateFormFromStore = () => {
    const cfg = localStore.getOfficeConfig();
    setCompanyName(cfg.companyName || '');
    setTaxId(cfg.taxId || '');
    setCity(cfg.city || '');
    setAddress(cfg.address || '');
    setSupportPhone(cfg.supportPhone || '');
    setReceiptFooterMessage(cfg.receiptFooterMessage || '');
    setOfficeServerUrl(cfg.officeServerUrl || 'http://192.168.1.10:8765');

    setPaperworkFeeEnabled(cfg.paperworkFeeEnabled ?? true);
    setPaperworkRateStr((cfg.paperworkRate || 5000).toString());
    setDefaultInterestRateStr(Math.round((cfg.defaultInterestRate || 0.2) * 100).toString());
    setDefaultInstallmentsCountStr((cfg.defaultInstallmentsCount || 30).toString());
    setExcludeSundays(cfg.excludeSundays ?? true);
    setGraceDaysStr((cfg.graceDays || 0).toString());

    setAllowRouteNewLoans(cfg.allowRouteNewLoans ?? true);
    setAllowCollectorExpenses(cfg.allowCollectorExpenses ?? true);
    setAllowRouteReorder(cfg.allowRouteReorder ?? false);
    setAllowPartialPayments(cfg.allowPartialPayments ?? true);
    setMaxNewLoanLimitStr((cfg.maxNewLoanLimit || 500000).toString());

    const loadedRoutes = [...localStore.getRoutes()];
    const loadedUsers = [...localStore.getUsers()];
    setRoutesList(loadedRoutes);
    setUsersList(loadedUsers);

    const caps: Record<string, { targetAdminStr: string; cashBaseStr: string }> = {};
    loadedRoutes.forEach((r) => {
      caps[r.id] = {
        targetAdminStr: (r.targetAdministrative ?? 0).toString(),
        cashBaseStr: (r.initialCashBase ?? 0).toString(),
      };
    });
    setRouteCapitals(caps);

    const adm = loadedUsers.find((u) => u.role === 'ADMIN' || u.role === 'SUPER_ADMIN');
    if (adm) {
      setAdminNameEdit(adm.name || 'Administración General');
      setAdminUserEdit(adm.username || 'admin');
      setAdminPassEdit('');
    }
  };

  useEffect(() => {
    if (visible) {
      const targetTab = initialTab || 'EMPRESA';
      setActiveTab(targetTab);
      const timer = setTimeout(() => {
        scrollToTab(targetTab);
        bodyScrollRef.current?.scrollTo({ y: 0, animated: false });
      }, 100);
      hydrateFormFromStore();
      setEditingRouteId(null);
      setRouteFeedback(null);
      return () => clearTimeout(timer);
    }
  }, [visible, initialTab]);

  const handleAdjustTargetAdmin = (routeId: string, deltaOrSet: number, isDelta: boolean) => {
    setRouteCapitals((prev) => {
      const cur = prev[routeId] || { targetAdminStr: '0', cashBaseStr: '0' };
      const currentVal = parseInt(cur.targetAdminStr.replace(/\D/g, ''), 10) || 0;
      const nextVal = isDelta ? Math.max(0, currentVal + deltaOrSet) : Math.max(0, deltaOrSet);
      return {
        ...prev,
        [routeId]: {
          ...cur,
          targetAdminStr: nextVal.toString(),
        },
      };
    });
  };

  const handleAdjustCashBase = (routeId: string, deltaOrSet: number, isDelta: boolean) => {
    setRouteCapitals((prev) => {
      const cur = prev[routeId] || { targetAdminStr: '20000000', cashBaseStr: '0' };
      const currentVal = parseInt(cur.cashBaseStr.replace(/\D/g, ''), 10) || 0;
      const nextVal = isDelta ? Math.max(0, currentVal + deltaOrSet) : Math.max(0, deltaOrSet);
      return {
        ...prev,
        [routeId]: {
          ...cur,
          cashBaseStr: nextVal.toString(),
        },
      };
    });
  };

  const handleSaveRouteCapital = async (routeId: string) => {
    const cur = routeCapitals[routeId];
    if (!cur) return;
    const targetAdmin = parseInt(cur.targetAdminStr.replace(/\D/g, ''), 10) || 0;
    const initialCashBase = parseInt(cur.cashBaseStr.replace(/\D/g, ''), 10) || 0;

    try {
      await localStore.updateRouteCapital({
        routeId,
        targetAdministrative: targetAdmin,
        initialCashBase,
      });
      const updatedRoutes = [...localStore.getRoutes()];
      setRoutesList(updatedRoutes);
      const targetRoute = updatedRoutes.find((r) => r.id === routeId);
      const routeLoans = localStore
        .getLoans()
        .filter((l) => l.routeId === routeId && l.status === 'ACTIVE');
      const carteraCalle = routeLoans.reduce((sum, l) => sum + (l.principal || 0), 0);
      const baseDisp = Math.max(0, targetAdmin - carteraCalle);

      Alert.alert(
        '¡Capital y Base Guardados!',
        `Ruta: ${targetRoute?.name || routeId}\n\n• Administrativo: ${formatCOP(targetAdmin)}\n• Base de Efectivo: ${formatCOP(initialCashBase)}\n• Cartera en Calle: ${formatCOP(carteraCalle)}\n• Base Calculada Disponible: ${formatCOP(baseDisp)}`
      );
      onSuccess();
    } catch (err: any) {
      Alert.alert('Error', err.message || 'No se pudo guardar el capital.');
    }
  };

  const handleSaveAdminCredentials = async () => {
    if (isSavingRouteCreds) return;
    setIsSavingRouteCreds(true);
    setRouteFeedback(null);
    const prevUsers = [...localStore.getUsers()];
    const prevRoutes = [...localStore.getRoutes()];
    try {
      const updatedAdmin = await localStore.updateAdminCredentials({
        name: adminNameEdit,
        username: adminUserEdit,
        password: adminPassEdit,
      });

      const syncRes = await cloudSyncEngine.syncUsersAndRoutesNow();
      if (!syncRes.ok) {
        // Garantía estricta: NUNCA dejar credenciales del Admin desincronizadas respecto a Supabase
        await localStore.saveUsersAndRoutes(prevUsers, prevRoutes);
        setUsersList([...localStore.getUsers()]);
        const prevAdm = prevUsers.find((u) => u.role === 'ADMIN' || u.role === 'SUPER_ADMIN');
        if (prevAdm) {
          setAdminNameEdit(prevAdm.name || 'Administración General');
          setAdminUserEdit(prevAdm.username || '');
        }
        const msg =
          syncRes.error ||
          'No se pudieron guardar las credenciales. Verifica tu conexión a internet e intenta de nuevo.';
        setRouteFeedback({ type: 'error', text: msg });
        notifyUser(
          syncRes.usernameConflict ? 'Usuario no disponible' : 'No se pudo guardar',
          msg
        );
        return;
      }

      setUsersList([...localStore.getUsers()]);
      const changedPass = adminPassEdit.trim();
      setAdminPassEdit('');
      try {
        const rawPrev = await safeStorage.getItem('@prestamos_remembered_credentials');
        const parsedPrev = rawPrev ? JSON.parse(rawPrev) : {};
        const effectivePassword = changedPass || parsedPrev?.password || '';
        if (effectivePassword) {
          await safeStorage.setItem(
            '@prestamos_remembered_credentials',
            JSON.stringify({ username: updatedAdmin.username, password: effectivePassword })
          );
        }
      } catch {}

      const msg = syncRes.skippedLocalOnly
        ? `Credenciales del administrador guardadas (${updatedAdmin.username}).`
        : `Credenciales del administrador guardadas y sincronizadas en la nube (${updatedAdmin.username}).`;

      setRouteFeedback({ type: 'success', text: msg });
      notifyUser('Credenciales de Administrador Actualizadas', msg);
      onSuccess();
    } catch (err: any) {
      const msg = err?.message || 'No se pudieron actualizar las credenciales.';
      setRouteFeedback({ type: 'error', text: msg });
      notifyUser('Aviso', msg);
    } finally {
      setIsSavingRouteCreds(false);
    }
  };

  const handleStartEditRoute = (route: Route, collector?: User) => {
    setEditingRouteId(route.id);
    setEditRouteName(route.name);
    setEditCollectorName(collector?.name || route.collectorName || route.name || '');
    setEditUsername(collector?.username || '');
    // Nunca precargar el hash criptográfico en el campo de clave: vacío = conservar clave actual
    setEditPassword('');
    setEditTargetAdminStr(String(route.targetAdministrative || 0));
    setEditInitialCashBaseStr(String(route.initialCashBase || 0));
    setEditExpectedCustomersStr(String(route.expectedCustomersCount || 40));
    setRouteFeedback(null);
  };

  const handleSaveEditedRoute = async () => {
    if (!editingRouteId || isSavingRouteCreds) return;
    setIsSavingRouteCreds(true);
    setRouteFeedback(null);
    const prevUsers = [...localStore.getUsers()];
    const prevRoutes = [...localStore.getRoutes()];
    try {
      const parsedAdmin = parseInt(editTargetAdminStr.replace(/\D/g, ''), 10) || 0;
      const parsedCashBase = parseInt(editInitialCashBaseStr.replace(/\D/g, ''), 10) || 0;
      const parsedCustomers = parseInt(editExpectedCustomersStr.replace(/\D/g, ''), 10) || 0;
      const { route, collector } = await localStore.updateRouteWithCredentials({
        routeId: editingRouteId,
        routeName: editRouteName,
        collectorName: editCollectorName,
        username: editUsername,
        password: editPassword,
        targetAdministrative: parsedAdmin,
        initialCashBase: parsedCashBase,
        expectedCustomersCount: parsedCustomers,
      });

      const syncRes = await cloudSyncEngine.syncUsersAndRoutesNow();
      if (!syncRes.ok) {
        // Garantía estricta: NUNCA dejar credenciales de ruta desincronizadas respecto a Supabase
        await localStore.saveUsersAndRoutes(prevUsers, prevRoutes);
        setRoutesList([...localStore.getRoutes()]);
        setUsersList([...localStore.getUsers()]);
        const msg =
          syncRes.error ||
          'No se pudieron guardar los cambios de la ruta. Verifica tu conexión a internet e intenta de nuevo.';
        setRouteFeedback({ type: 'error', text: msg });
        notifyUser(
          syncRes.usernameConflict ? 'Usuario no disponible' : 'No se pudo guardar',
          msg
        );
        return;
      }

      setRoutesList([...localStore.getRoutes()]);
      setUsersList([...localStore.getUsers()]);
      setEditingRouteId(null);
      setEditPassword('');

      const msg = syncRes.skippedLocalOnly
        ? `Ruta "${route.name}" y usuario "${collector.username}" guardados correctamente.`
        : `Ruta "${route.name}" y credenciales del cobrador "${collector.username}" guardadas y sincronizadas en la nube. Ya puedes iniciar sesión con este usuario.`;

      setRouteFeedback({ type: 'success', text: msg });
      notifyUser('Ruta y Credenciales Guardadas', msg);
      onSuccess();
    } catch (err: any) {
      const msg = err?.message || 'No se pudo actualizar la ruta.';
      setRouteFeedback({ type: 'error', text: msg });
      notifyUser('Aviso', msg);
    } finally {
      setIsSavingRouteCreds(false);
    }
  };

  const handleDeleteRouteItem = (route: Route) => {
    if (routesList.length <= 1) {
      notifyUser('Aviso', 'La oficina debe conservar al menos 1 ruta activa.');
      return;
    }
    const routeCustomersCount = localStore
      .getCustomers()
      .filter((c) => c.routeId === route.id).length;
    const routeLoansCount = localStore
      .getLoans()
      .filter((l) => l.routeId === route.id).length;
    if (routeCustomersCount > 0 || routeLoansCount > 0) {
      notifyUser(
        'Ruta con cartera activa',
        `La ruta "${route.name}" tiene ${routeCustomersCount} cliente(s) y ${routeLoansCount} crédito(s) asociados. Trasládalos a otra ruta antes de eliminarla.`
      );
      return;
    }
    const executeDelete = async () => {
      try {
        const cloudRes = await cloudSyncEngine.deleteRouteInCloud(route.id);
        if (!cloudRes.ok) {
          notifyUser('No se pudo eliminar', cloudRes.error || 'Verifica tu conexión a internet e intenta de nuevo.');
          return;
        }
        await localStore.deleteRoute(route.id);
        setRoutesList([...localStore.getRoutes()]);
        setUsersList([...localStore.getUsers()]);
        onSuccess();
      } catch (err: any) {
        notifyUser('Error', err.message || 'No se pudo eliminar la ruta.');
      }
    };

    if (Platform.OS === 'web') {
      const ok = window.confirm(`¿Desea eliminar la ruta "${route.name}" y su credencial de cobrador?`);
      if (ok) executeDelete();
    } else {
      Alert.alert(
        '¿Eliminar Ruta?',
        `¿Desea eliminar "${route.name}" y su credencial de cobrador?`,
        [
          { text: 'Cancelar', style: 'cancel' },
          { text: 'Eliminar', style: 'destructive', onPress: executeDelete },
        ]
      );
    }
  };

  const togglePasswordVisibility = (userId: string) => {
    setRevealedPasswords((prev) => ({
      ...prev,
      [userId]: !prev[userId],
    }));
  };

  const handleCreateRouteWithCredentials = async () => {
    if (isSavingRouteCreds) return;
    const cleanName = newRouteName.trim();
    const cleanUser = newUsername.trim().toLowerCase();
    const cleanPass = newPassword.trim();
    if (!cleanName || !cleanUser || !cleanPass) {
      const msg = 'Por favor ingresa el nombre de la ruta, usuario y contraseña.';
      setRouteFeedback({ type: 'error', text: msg });
      notifyUser('Campos Incompletos', msg);
      return;
    }
    const passErr = validateSecurePassword(cleanPass, 'la contraseña de la ruta');
    if (passErr) {
      setRouteFeedback({ type: 'error', text: passErr });
      notifyUser('Contraseña insegura', passErr);
      return;
    }
    const localDup = localStore
      .getUsers()
      .find((u) => (u.username || '').trim().toLowerCase() === cleanUser);
    if (localDup) {
      const msg = `El usuario "${cleanUser}" ya está siendo usado por otro miembro de la oficina.`;
      setRouteFeedback({ type: 'error', text: msg });
      notifyUser('Usuario duplicado', msg);
      return;
    }

    setIsSavingRouteCreds(true);
    setRouteFeedback(null);
    const prevUsers = [...localStore.getUsers()];
    const prevRoutes = [...localStore.getRoutes()];
    try {
      const suffix = `${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
      const routeId = `route-${suffix}`;
      const collectorId = `usr-col-${suffix}`;
      const colDisplayName = newCollectorName.trim() || cleanName;
      const parsedNewAdmin = parseInt(newTargetAdminStr.replace(/\D/g, ''), 10) || 0;
      const parsedNewCashBase = parseInt(newInitialCashBaseStr.replace(/\D/g, ''), 10) || 0;
      const parsedNewCustomers = parseInt(newExpectedCustomersStr.replace(/\D/g, ''), 10) || 40;

      const newCollector: User = {
        id: collectorId,
        name: colDisplayName,
        username: cleanUser,
        password: hashPassword(cleanPass),
        email: `${cleanUser}@oficina.com`,
        role: 'COBRADOR',
        routeId,
        assignedRouteIds: [routeId],
        isActive: true,
        createdAt: new Date().toISOString(),
      };

      const newRoute: Route = {
        id: routeId,
        name: cleanName,
        code: `R-${prevRoutes.length + 1}`,
        collectorId: collectorId,
        collectorName: colDisplayName,
        isActive: true,
        description: `Ruta asignada a ${colDisplayName}`,
        targetAdministrative: parsedNewAdmin,
        expectedCustomersCount: parsedNewCustomers,
        initialCashBase: parsedNewCashBase,
        createdAt: new Date().toISOString(),
      };

      const updatedUsers = [...prevUsers, newCollector];
      const updatedRoutes = [...prevRoutes, newRoute];

      await localStore.saveUsersAndRoutes(updatedUsers, updatedRoutes);

      const syncRes = await cloudSyncEngine.syncUsersAndRoutesNow();
      if (!syncRes.ok) {
        await localStore.saveUsersAndRoutes(prevUsers, prevRoutes);
        setUsersList([...localStore.getUsers()]);
        setRoutesList([...localStore.getRoutes()]);
        const msg =
          syncRes.error ||
          'No se pudo registrar la nueva ruta. Verifica tu conexión a internet e intenta de nuevo.';
        setRouteFeedback({ type: 'error', text: msg });
        notifyUser(
          syncRes.usernameConflict ? 'Usuario no disponible' : 'No se pudo guardar',
          msg
        );
        return;
      }

      setUsersList([...localStore.getUsers()]);
      setRoutesList([...localStore.getRoutes()]);
      setShowNewRouteForm(false);
      setNewRouteName('');
      setNewCollectorName('');
      setNewUsername('');
      setNewPassword('');
      setNewTargetAdminStr('0');
      setNewInitialCashBaseStr('0');
      setNewExpectedCustomersStr('40');

      const msg = syncRes.skippedLocalOnly
        ? `Se habilitó "${newRoute.name}" localmente (${newCollector.username}).`
        : `Se habilitó "${newRoute.name}" y se sincronizó en la nube.\n\nUsuario: ${newCollector.username}\nYa puedes iniciar sesión con estas credenciales.`;
      setRouteFeedback({ type: 'success', text: msg });
      notifyUser('¡Ruta Creada y Sincronizada!', msg);
      onSuccess();
    } catch (err: any) {
      const msg = err?.message || 'No se pudo guardar la ruta.';
      setRouteFeedback({ type: 'error', text: msg });
      notifyUser('Error al crear ruta', msg);
    } finally {
      setIsSavingRouteCreds(false);
    }
  };

  const handleResetDefaults = () => {
    const applyDefaults = () => {
      const def = DEFAULT_OFFICE_CONFIG;
      setCompanyName(def.companyName);
      setTaxId(def.taxId);
      setCity(def.city);
      setAddress(def.address);
      setSupportPhone(def.supportPhone);
      setReceiptFooterMessage(def.receiptFooterMessage);
      setPaperworkFeeEnabled(true);
      setPaperworkRateStr('5000');
      setDefaultInterestRateStr('20');
      setDefaultInstallmentsCountStr('30');
      setExcludeSundays(true);
      setGraceDaysStr('0');
      setAllowRouteNewLoans(true);
      setAllowCollectorExpenses(true);
      setAllowRouteReorder(false);
      setAllowPartialPayments(true);
      setMaxNewLoanLimitStr('500000');
    };

    if (Platform.OS === 'web') {
      const ok = window.confirm('¿Desea restaurar la configuración estándar para oficinas de crédito?');
      if (ok) applyDefaults();
    } else {
      Alert.alert(
        'Restablecer Valores Recomendados',
        '¿Desea restaurar la configuración estándar para oficinas de crédito?',
        [
          { text: 'Cancelar', style: 'cancel' },
          { text: 'Restablecer', style: 'destructive', onPress: applyDefaults },
        ]
      );
    }
  };

  const handleSave = async () => {
    if (!companyName.trim()) {
      Alert.alert('Campo Requerido', 'Por favor ingresa el nombre de la empresa u oficina.');
      return;
    }

    setIsSaving(true);
    try {
      const currentCfg = localStore.getOfficeConfig();
      const updatedConfig: OfficeCompanyConfig = {
        ...currentCfg,
        companyName: companyName.trim(),
        taxId: taxId.trim(),
        city: city.trim(),
        address: address.trim(),
        supportPhone: supportPhone.trim(),
        receiptFooterMessage: receiptFooterMessage.trim(),
        paperworkFeeEnabled,
        defaultInterestRate: (parseFloat(defaultInterestRateStr) || 20) / 100,
        defaultInstallmentsCount: parseInt(defaultInstallmentsCountStr, 10) || 30,
        defaultFrequency: currentCfg.defaultFrequency || 'DAILY',
        excludeSundays,
        paperworkRate: parseInt(paperworkRateStr.replace(/\D/g, ''), 10) || 5000,
        graceDays: parseInt(graceDaysStr, 10) || 0,
        allowRouteNewLoans,
        allowCollectorExpenses,
        allowRouteReorder,
        allowPartialPayments,
        maxNewLoanLimit: parseInt(maxNewLoanLimitStr.replace(/\D/g, ''), 10) || 500000,
        routeInitialCashBase: currentCfg.routeInitialCashBase ?? 0,
        officeServerUrl: officeServerUrl.trim() || 'http://192.168.1.10:8765',
      };

      await localStore.updateOfficeConfig(updatedConfig);
      Alert.alert(
        '¡Configuración Operativa Guardada!',
        `Los parámetros de "${updatedConfig.companyName}" han sido actualizados exitosamente.`
      );
      onSuccess();
      onClose();
    } catch (err: any) {
      Alert.alert('Error', err.message || 'No se pudo guardar la configuración.');
    } finally {
      setIsSaving(false);
    }
  };

  const handleExportBackup = async () => {
    try {
      const json = localStore.exportFullBackupJSON();
      const dateStr = getLocalTodayStr();
      if (Platform.OS === 'web' && typeof document !== 'undefined') {
        const blob = new Blob([json], { type: 'application/json' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = `cartera_respaldo_${dateStr}.json`;
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        URL.revokeObjectURL(url);
        window.alert('Copia de seguridad descargada exitosamente en formato JSON.');
      } else {
        setRestoreJsonInput(json);
        await Share.share({
          title: `cartera_respaldo_${dateStr}.json`,
          message: json,
        });
      }
    } catch (err: any) {
      if (Platform.OS === 'web') window.alert(err.message || 'Error al exportar');
      else Alert.alert('Error', err.message || 'Error al exportar');
    }
  };

  const handleCopyBackup = async () => {
    try {
      const json = localStore.exportFullBackupJSON();
      if (Platform.OS === 'web' && typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(json);
        window.alert(
          'Respaldo JSON completo copiado al portapapeles (incluye rutas, base inicial, clientes, créditos y cobros).'
        );
      } else {
        setRestoreJsonInput(json);
        await Share.share({
          title: `cartera_respaldo_${getLocalTodayStr()}.json`,
          message: json,
        });
      }
    } catch (err: any) {
      const json = localStore.exportFullBackupJSON();
      setRestoreJsonInput(json);
      if (Platform.OS === 'web') {
        window.alert(
          'El navegador bloqueó el portapapeles automático. El respaldo quedó cargado abajo en el cuadro de texto para copiarlo.'
        );
      } else {
        Alert.alert('Respaldo listo', 'El respaldo quedó disponible para compartir o copiar.');
      }
    }
  };

  const handleRestoreFromFileWeb = () => {
    if (Platform.OS !== 'web' || typeof document === 'undefined') return;
    const input = document.createElement('input');
    input.type = 'file';
    input.accept = '.json,application/json';
    input.onchange = async (event: any) => {
      const file = event?.target?.files?.[0];
      if (!file) return;
      try {
        const text = await file.text();
        let parsed: any;
        try {
          parsed = JSON.parse(text);
        } catch {
          window.alert('El archivo seleccionado no es un JSON válido.');
          return;
        }
        const custCount = Array.isArray(parsed?.customers) ? parsed.customers.length : 0;
        const loanCount = Array.isArray(parsed?.loans) ? parsed.loans.length : 0;
        const routeCount = Array.isArray(parsed?.routes) ? parsed.routes.length : 0;
        const confirmed = window.confirm(
          `¿Restaurar el archivo "${file.name}"?\n\n` +
            `• Clientes: ${custCount}\n` +
            `• Créditos: ${loanCount}\n` +
            `• Rutas incluidas: ${routeCount}\n\n` +
            'Se reemplazarán los datos locales actuales de este dispositivo por los del respaldo.'
        );
        if (!confirmed) return;

        setIsRestoring(true);
        const res = await localStore.restoreFullBackupJSON(text);
        window.alert(
          `Respaldo restaurado con éxito (${res.customersCount} clientes, ${res.loansCount} créditos).`
        );
        setRestoreJsonInput('');
        onSuccess();
        onClose();
      } catch (err: any) {
        window.alert(err?.message || 'Error al restaurar el archivo JSON.');
      } finally {
        setIsRestoring(false);
      }
    };
    input.click();
  };

  const handleRestoreBackup = async () => {
    if (!restoreJsonInput.trim()) {
      if (Platform.OS === 'web') window.alert('Pegue el texto JSON del respaldo.');
      else Alert.alert('Campo Vacío', 'Pegue el texto JSON del respaldo.');
      return;
    }

    const confirmMsg =
      '¿Está seguro de restaurar esta copia de seguridad? Se reemplazarán los datos actuales de la ruta por los datos del archivo.';
    if (Platform.OS === 'web') {
      const confirmed = window.confirm(confirmMsg);
      if (!confirmed) return;
    }

    try {
      setIsRestoring(true);
      const res = await localStore.restoreFullBackupJSON(restoreJsonInput.trim());
      if (Platform.OS === 'web') {
        window.alert(`Respaldo restaurado con éxito (${res.customersCount} clientes, ${res.loansCount} créditos).`);
      } else {
        Alert.alert('Éxito', `Respaldo restaurado con éxito (${res.customersCount} clientes, ${res.loansCount} créditos).`);
      }
      setRestoreJsonInput('');
      onSuccess();
      onClose();
    } catch (err: any) {
      if (Platform.OS === 'web') window.alert(err.message || 'Error al restaurar');
      else Alert.alert('Error al restaurar', err.message || 'Error al restaurar');
    } finally {
      setIsRestoring(false);
    }
  };

  if (!visible) return null;

  return (
    <Modal
      visible={visible}
      animationType="slide"
      transparent
      statusBarTranslucent={false}
      onRequestClose={onClose}
    >
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : undefined}
        style={[styles.overlay, { paddingTop: Math.max(insets.top, 12) }]}
      >
        <View
          style={[
            styles.sheet,
            { paddingBottom: Math.max(insets.bottom, 12) + 4 },
          ]}
        >
          <View style={styles.sheetHandle} />

          {/* Header */}
          <View style={styles.header}>
            <View style={styles.headerTitleRow}>
              <View style={styles.headerIconCircle}>
                <Building2 size={20} color={COLORS.primary} />
              </View>
              <View style={{ flex: 1 }}>
                <Text style={styles.title}>Panel Operativo de la Oficina</Text>
                <Text style={styles.subtitle}>
                  Configuración del negocio, políticas y credenciales de ruta
                </Text>
              </View>
            </View>
            <TouchableOpacity onPress={onClose} style={styles.closeBtn}>
              <X size={18} color={COLORS.textSecondary} />
            </TouchableOpacity>
          </View>

          {/* Barra de 6 Tabs Operativas Segura y Auto-Desplazable */}
          <View style={styles.tabBarWrapper}>
            <ScrollView
              ref={tabScrollRef}
              horizontal
              showsHorizontalScrollIndicator={false}
              style={styles.tabBarScroll}
              contentContainerStyle={styles.tabBar}
            >
              {OFFICE_TABS.map((tab) => {
                const isActive = activeTab === tab.key;
                return (
                  <TouchableOpacity
                    key={tab.key}
                    onLayout={(e) => {
                      tabLayouts.current[tab.key] = e.nativeEvent.layout;
                      if (activeTab === tab.key) {
                        scrollToTab(tab.key);
                      }
                    }}
                    style={[styles.tabBtn, isActive && styles.tabBtnActive]}
                    onPress={() => handleSelectTab(tab.key)}
                    activeOpacity={0.7}
                  >
                    <Text
                      style={[styles.tabText, isActive && styles.tabTextActive]}
                      numberOfLines={1}
                    >
                      {tab.label}
                    </Text>
                  </TouchableOpacity>
                );
              })}
            </ScrollView>
          </View>

          <ScrollView
            ref={bodyScrollRef}
            style={styles.body}
            contentContainerStyle={styles.bodyContent}
            keyboardShouldPersistTaps="handled"
            showsVerticalScrollIndicator={false}
          >
            {/* PESTAÑA 1: DATOS DE EMPRESA */}
            {activeTab === 'EMPRESA' && (
              <View style={styles.sectionContainer}>
                <View style={styles.inputGroup}>
                  <Text style={styles.inputLabel}>Razón Social / Nombre Comercial *</Text>
                  <TextInput
                    style={styles.textInput}
                    value={companyName}
                    onChangeText={setCompanyName}
                    placeholder="Ej. Inversiones & Créditos El Dorado"
                    placeholderTextColor={COLORS.textMuted}
                  />
                </View>

                <View style={styles.inputRow}>
                  <View style={[styles.inputGroup, { flex: 1, marginRight: 8 }]}>
                    <Text style={styles.inputLabel}>NIT / Identificación</Text>
                    <TextInput
                      style={styles.textInput}
                      value={taxId}
                      onChangeText={setTaxId}
                      placeholder="901.458.789-1"
                      placeholderTextColor={COLORS.textMuted}
                    />
                  </View>
                  <View style={[styles.inputGroup, { flex: 1 }]}>
                    <Text style={styles.inputLabel}>Ciudad Principal</Text>
                    <TextInput
                      style={styles.textInput}
                      value={city}
                      onChangeText={setCity}
                      placeholder="Barranquilla"
                      placeholderTextColor={COLORS.textMuted}
                    />
                  </View>
                </View>

                <View style={styles.inputGroup}>
                  <Text style={styles.inputLabel}>Dirección de la Oficina</Text>
                  <TextInput
                    style={styles.textInput}
                    value={address}
                    onChangeText={setAddress}
                    placeholder="Calle 72 # 48-25, Oficina 302"
                    placeholderTextColor={COLORS.textMuted}
                  />
                </View>

                <View style={styles.inputGroup}>
                  <Text style={styles.inputLabel}>Teléfono / WhatsApp de Atención</Text>
                  <TextInput
                    style={styles.textInput}
                    value={supportPhone}
                    onChangeText={setSupportPhone}
                    placeholder="+57 300 123 4567"
                    placeholderTextColor={COLORS.textMuted}
                    keyboardType="phone-pad"
                  />
                </View>

                <View style={styles.inputGroup}>
                  <Text style={styles.inputLabel}>Mensaje Pie de Comprobante / Recibo</Text>
                  <TextInput
                    style={[styles.textInput, { height: 60, textAlignVertical: 'top' }]}
                    value={receiptFooterMessage}
                    onChangeText={setReceiptFooterMessage}
                    placeholder="Gracias por su puntualidad • Conserve este comprobante"
                    placeholderTextColor={COLORS.textMuted}
                    multiline
                  />
                  <Text style={styles.inputHelp}>
                    Este mensaje se imprime al final de los recibos de WhatsApp y tirillas.
                  </Text>
                </View>

                <View style={styles.inputGroup}>
                  <Text style={styles.inputLabel}>URL Servidor LAN / Sede Principal</Text>
                  <TextInput
                    style={styles.textInput}
                    value={officeServerUrl}
                    onChangeText={setOfficeServerUrl}
                    placeholder="http://192.168.1.10:8765"
                    placeholderTextColor={COLORS.textMuted}
                    autoCapitalize="none"
                    autoCorrect={false}
                  />
                  <Text style={styles.inputHelp}>
                    Dirección IP del computador de escritorio para sincronización Wi-Fi y actualización de instaladores APK.
                  </Text>
                </View>

                {/* Sección de Actualizaciones del Sistema */}
                <View
                  style={{
                    marginTop: 12,
                    padding: 14,
                    backgroundColor: '#F8FAFC',
                    borderRadius: 14,
                    borderWidth: 1,
                    borderColor: '#E2E8F0',
                  }}
                >
                  <View
                    style={{
                      flexDirection: 'row',
                      alignItems: 'center',
                      justifyContent: 'space-between',
                      marginBottom: 6,
                    }}
                  >
                    <Text style={{ fontSize: 13, fontWeight: '700', color: COLORS.navy }}>
                      Actualizaciones del Sistema
                    </Text>
                    <View
                      style={{
                        backgroundColor: '#EEF2FF',
                        paddingHorizontal: 8,
                        paddingVertical: 2,
                        borderRadius: 8,
                      }}
                    >
                      <Text style={{ fontSize: 11, fontWeight: '700', color: COLORS.primary }}>
                        {getDisplayAppVersion()}
                      </Text>
                    </View>
                  </View>
                  <Text style={{ fontSize: 12, color: COLORS.textSecondary, marginBottom: 10, lineHeight: 16 }}>
                    Consulta parches OTA silenciosos en la nube y nuevas versiones de instalador APK en la oficina.
                  </Text>
                  <TouchableOpacity
                    style={{
                      flexDirection: 'row',
                      alignItems: 'center',
                      justifyContent: 'center',
                      backgroundColor: COLORS.primary,
                      paddingVertical: 10,
                      borderRadius: 10,
                      gap: 6,
                    }}
                    onPress={() => checkAllUpdates({ silent: false, serverUrl: officeServerUrl })}
                    activeOpacity={0.8}
                  >
                    <RefreshCw size={15} color="#FFFFFF" />
                    <Text style={{ color: '#FFFFFF', fontSize: 13, fontWeight: '700' }}>
                      Comprobar Actualizaciones Ahora
                    </Text>
                  </TouchableOpacity>
                </View>
              </View>
            )}

            {/* PESTAÑA 2: ADMINISTRATIVO, CARTERA & BASE (REGLA FUNDAMENTAL) */}
            {activeTab === 'CAPITAL' && (() => {
              const todayStr = getLocalTodayStr();
              const globalMetrics = localStore.getDailyRouteMetrics(todayStr);
              const allLoans = localStore.getLoans().filter((l) => l.status === 'ACTIVE');
              const displayGlobalAdmin = globalMetrics.totalAdministrativeCapital;
              const displayGlobalCartera = globalMetrics.activeCapitalInStreet;
              const displayGlobalBase = globalMetrics.cashAvailableInHand;

              return (
                <View style={styles.sectionContainer}>
                  {/* Banner Explicativo de la Fórmula Maestra */}
                  <View style={styles.capFormulaCard}>
                    <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6, marginBottom: 4 }}>
                      <Text style={styles.capFormulaBadge}>REGLA DE ORO FINANCIERA (MODELO B: EFECTIVO EN BOLSILLO)</Text>
                    </View>
                    <Text style={styles.capFormulaTitle}>
                      Administrativo = Cartera en Calle + Base en Mano
                    </Text>
                    <Text style={styles.capFormulaDescription}>
                      • <Text style={{ fontWeight: '800', color: '#FFFFFF' }}>Administrativo:</Text> Es el patrimonio total o cupo de trabajo de la ruta.{'\n'}
                      • <Text style={{ fontWeight: '800', color: '#FFFFFF' }}>Cartera en Calle:</Text> Saldo total pendiente de cobro en poder de los clientes en créditos activos.{'\n'}
                      • <Text style={{ fontWeight: '800', color: '#FFFFFF' }}>Base en Mano:</Text> Efectivo físico real que el cobrador lleva en el bolsillo. Disminuye con cada desembolso en efectivo y aumenta con cada cobro recibido.
                    </Text>
                  </View>

                  {/* Resumen Global Consolidado */}
                  <View style={styles.capGlobalCard}>
                    <Text style={styles.capGlobalTitle}>CONSOLIDADO GENERAL (TODAS LAS RUTAS)</Text>
                    <View style={styles.capGlobalGrid}>
                      <View style={[styles.capGlobalCol, { minWidth: 0 }]}>
                        <Text style={styles.capGlobalLabel}>ADMINISTRATIVO</Text>
                        <Text
                          style={[
                            styles.capGlobalValue,
                            {
                              fontSize:
                                Math.abs(displayGlobalAdmin) >= 100_000_000 ? 11 : Math.abs(displayGlobalAdmin) >= 10_000_000 ? 12 : 13.5,
                            },
                          ]}
                          numberOfLines={1}
                          adjustsFontSizeToFit
                        >
                          {formatCOP(displayGlobalAdmin)}
                        </Text>
                        <Text style={styles.capGlobalHint}>Cupo global red</Text>
                      </View>
                      <Text style={styles.capGlobalOperator}>=</Text>
                      <View style={[styles.capGlobalCol, { minWidth: 0 }]}>
                        <Text style={[styles.capGlobalLabel, { color: '#0F766E' }]}>CARTERA CALLE</Text>
                        <Text
                          style={[
                            styles.capGlobalValue,
                            {
                              color: '#0F766E',
                              fontSize:
                                Math.abs(displayGlobalCartera) >= 100_000_000 ? 11 : Math.abs(displayGlobalCartera) >= 10_000_000 ? 12 : 13.5,
                            },
                          ]}
                          numberOfLines={1}
                          adjustsFontSizeToFit
                        >
                          {formatCOP(displayGlobalCartera)}
                        </Text>
                        <Text style={styles.capGlobalHint}>{allLoans.length} créditos activos</Text>
                      </View>
                      <Text style={styles.capGlobalOperator}>+</Text>
                      <View style={[styles.capGlobalCol, { minWidth: 0 }]}>
                        <Text style={[styles.capGlobalLabel, { color: '#0284C7' }]}>BASE EN MANO</Text>
                        <Text
                          style={[
                            styles.capGlobalValue,
                            {
                              color: '#0284C7',
                              fontSize:
                                Math.abs(displayGlobalBase) >= 100_000_000 ? 11 : Math.abs(displayGlobalBase) >= 10_000_000 ? 12 : 13.5,
                            },
                          ]}
                          numberOfLines={1}
                          adjustsFontSizeToFit
                        >
                          {formatCOP(displayGlobalBase)}
                        </Text>
                        <Text style={styles.capGlobalHint}>Efectivo en bolsillo</Text>
                      </View>
                    </View>
                  </View>

                  {/* Listado y Edición de cada Ruta */}
                  <Text style={styles.sectionHeaderTitle}>
                    CONFIGURACIÓN DE ADMINISTRATIVO Y BASE POR RUTA ({routesList.length})
                  </Text>
                  <Text style={styles.sectionHeaderSub}>
                    Ajusta el cupo total (Administrativo) y la base de efectivo para cada cobrador y presiona Guardar. Los cambios impactarán de inmediato en los paneles operativos.
                  </Text>

                  {routesList.map((route) => {
                    const collector = usersList.find((u) => u.id === route.collectorId);
                    const routeLoans = localStore
                      .getLoans()
                      .filter((l) => l.routeId === route.id && l.status === 'ACTIVE');
                    const rtMetrics = localStore.getDailyRouteMetrics(todayStr, route.id);
                    const capData = routeCapitals[route.id] || {
                      targetAdminStr: (route.targetAdministrative || 0).toString(),
                      cashBaseStr: (route.initialCashBase || 0).toString(),
                    };
                    const curTargetAdmin = parseInt(capData.targetAdminStr.replace(/\D/g, ''), 10) || 0;
                    const curInitialBase = parseInt(capData.cashBaseStr.replace(/\D/g, ''), 10) || 0;
                    const displayAdmin = rtMetrics.totalAdministrativeCapital;
                    const displayCartera = rtMetrics.activeCapitalInStreet;
                    const displayBase = rtMetrics.cashAvailableInHand;

                    return (
                      <View key={route.id} style={styles.routeCapConfigCard}>
                        <View style={styles.routeCapCardHeader}>
                          <View style={{ flex: 1 }}>
                            <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6 }}>
                              <Text style={styles.routeCapName}>{route.name}</Text>
                              <View style={styles.routeCapPill}>
                                <Text style={styles.routeCapPillText}>{route.code}</Text>
                              </View>
                            </View>
                            <Text style={styles.routeCapCollector}>
                              Cobrador: <Text style={{ fontWeight: '700', color: COLORS.textPrimary }}>{collector?.name || route.collectorName || 'Sin asignar'}</Text>
                            </Text>
                          </View>
                        </View>

                        {/* Triada en vivo de esta ruta */}
                        <View style={styles.routeCapTriadRow}>
                          <View style={styles.routeCapTriadCol}>
                            <Text style={styles.routeCapTriadColLabel}>ADMINISTRATIVO</Text>
                            <Text style={styles.routeCapTriadColVal}>{formatCOP(displayAdmin)}</Text>
                          </View>
                          <Text style={styles.routeCapTriadOp}>=</Text>
                          <View style={styles.routeCapTriadCol}>
                            <Text style={[styles.routeCapTriadColLabel, { color: '#0F766E' }]}>CARTERA EN CALLE</Text>
                            <Text style={[styles.routeCapTriadColVal, { color: '#0F766E' }]}>{formatCOP(displayCartera)}</Text>
                            <Text style={styles.routeCapTriadColSub}>{routeLoans.length} créditos</Text>
                          </View>
                          <Text style={styles.routeCapTriadOp}>+</Text>
                          <View style={styles.routeCapTriadCol}>
                            <Text style={[styles.routeCapTriadColLabel, { color: '#0284C7' }]}>BASE EN MANO</Text>
                            <Text style={[styles.routeCapTriadColVal, { color: '#0284C7' }]}>
                              {formatCOP(displayBase)}
                            </Text>
                            <Text style={styles.routeCapTriadColSub}>En bolsillo</Text>
                          </View>
                        </View>

                        {/* Input 1: Administrativo Asignado */}
                        <View style={styles.inputGroup}>
                          <Text style={styles.inputLabel}>Administrativo Asignado a esta Ruta ($ COP)</Text>
                          <TextInput
                            style={styles.textInput}
                            value={capData.targetAdminStr}
                            onChangeText={(text) => {
                              const clean = text.replace(/\D/g, '');
                              setRouteCapitals((prev) => ({
                                ...prev,
                                [route.id]: {
                                  ...(prev[route.id] || { cashBaseStr: '0' }),
                                  targetAdminStr: clean,
                                },
                              }));
                            }}
                            keyboardType="numeric"
                            placeholder="20000000"
                            placeholderTextColor={COLORS.textMuted}
                          />
                          {/* Presets rápidos para Administrativo */}
                          <View style={styles.presetsRow}>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustTargetAdmin(route.id, 1000000, true)}>
                              <Text style={styles.presetPillText}>+$1M</Text>
                            </TouchableOpacity>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustTargetAdmin(route.id, 5000000, true)}>
                              <Text style={styles.presetPillText}>+$5M</Text>
                            </TouchableOpacity>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustTargetAdmin(route.id, 10000000, false)}>
                              <Text style={styles.presetPillText}>$10M</Text>
                            </TouchableOpacity>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustTargetAdmin(route.id, 20000000, false)}>
                              <Text style={styles.presetPillText}>$20M</Text>
                            </TouchableOpacity>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustTargetAdmin(route.id, 30000000, false)}>
                              <Text style={styles.presetPillText}>$30M</Text>
                            </TouchableOpacity>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustTargetAdmin(route.id, 50000000, false)}>
                              <Text style={styles.presetPillText}>$50M</Text>
                            </TouchableOpacity>
                          </View>
                        </View>

                        {/* Input 2: Base de Efectivo en Mano / Inicial */}
                        <View style={styles.inputGroup}>
                          <Text style={styles.inputLabel}>Base de Efectivo Asignada / Inicial ($ COP)</Text>
                          <TextInput
                            style={styles.textInput}
                            value={capData.cashBaseStr}
                            onChangeText={(text) => {
                              const clean = text.replace(/\D/g, '');
                              setRouteCapitals((prev) => ({
                                ...prev,
                                [route.id]: {
                                  ...(prev[route.id] || { targetAdminStr: '20000000' }),
                                  cashBaseStr: clean,
                                },
                              }));
                            }}
                            keyboardType="numeric"
                            placeholder="0"
                            placeholderTextColor={COLORS.textMuted}
                          />
                          {/* Presets rápidos para Base */}
                          <View style={styles.presetsRow}>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustCashBase(route.id, 500000, true)}>
                              <Text style={styles.presetPillText}>+$500k</Text>
                            </TouchableOpacity>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustCashBase(route.id, 1000000, true)}>
                              <Text style={styles.presetPillText}>+$1M</Text>
                            </TouchableOpacity>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustCashBase(route.id, 1000000, false)}>
                              <Text style={styles.presetPillText}>$1M</Text>
                            </TouchableOpacity>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustCashBase(route.id, 2000000, false)}>
                              <Text style={styles.presetPillText}>$2M</Text>
                            </TouchableOpacity>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustCashBase(route.id, 3000000, false)}>
                              <Text style={styles.presetPillText}>$3M</Text>
                            </TouchableOpacity>
                            <TouchableOpacity style={styles.presetPill} onPress={() => handleAdjustCashBase(route.id, 5000000, false)}>
                              <Text style={styles.presetPillText}>$5M</Text>
                            </TouchableOpacity>
                          </View>
                        </View>

                        {/* Botón Guardar Capital de esta Ruta */}
                        <TouchableOpacity
                          style={styles.routeCapSaveBtn}
                          activeOpacity={0.8}
                          onPress={() => handleSaveRouteCapital(route.id)}
                        >
                          <CheckCircle size={15} color="#FFFFFF" style={{ marginRight: 6 }} />
                          <Text style={styles.routeCapSaveBtnText}>
                            Guardar Administrativo y Base de esta Ruta
                          </Text>
                        </TouchableOpacity>
                      </View>
                    );
                  })}
                </View>
              );
            })()}

            {/* PESTAÑA 3: POLÍTICAS DE CRÉDITO Y COBRO (AUDIO 2) */}
            {activeTab === 'CREDITO' && (
              <View style={styles.sectionContainer}>
                {/* Switch de Papelería / Cartulina */}
                <View style={styles.highlightSwitchCard}>
                  <View style={{ flex: 1, marginRight: 12 }}>
                    <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6 }}>
                      <FileText size={16} color={paperworkFeeEnabled ? COLORS.primary : COLORS.textMuted} />
                      <Text style={styles.switchTitle}>¿Cobrar Papelería / Cartulina?</Text>
                    </View>
                    <Text style={styles.switchSub}>
                      {paperworkFeeEnabled
                        ? 'Activo: Se descuenta la tarifa configurada al momento del desembolso.'
                        : 'Desactivado: La oficina entrega el 100% del capital sin descontar papelería.'}
                    </Text>
                  </View>
                  <Switch
                    value={paperworkFeeEnabled}
                    onValueChange={setPaperworkFeeEnabled}
                    trackColor={{ false: COLORS.border, true: COLORS.primary }}
                    thumbColor="#FFFFFF"
                  />
                </View>

                {paperworkFeeEnabled && (
                  <View style={styles.inputGroup}>
                    <Text style={styles.inputLabel}>Tarifa de Papelería por cada $100.000 ($)</Text>
                    <TextInput
                      style={styles.textInput}
                      value={paperworkRateStr}
                      onChangeText={setPaperworkRateStr}
                      keyboardType="numeric"
                      placeholder="5000"
                      placeholderTextColor={COLORS.textMuted}
                    />
                    <Text style={styles.inputHelp}>
                      Ejemplo: $5.000 por cada $100.000 prestados (en un préstamo de $300.000 descuenta $15.000).
                    </Text>
                  </View>
                )}

                <View style={styles.inputRow}>
                  <View style={[styles.inputGroup, { flex: 1, marginRight: 8 }]}>
                    <Text style={styles.inputLabel}>Tasa Sugerida por Operación (%)</Text>
                    <TextInput
                      style={styles.textInput}
                      value={defaultInterestRateStr}
                      onChangeText={setDefaultInterestRateStr}
                      keyboardType="numeric"
                      placeholder="20"
                      placeholderTextColor={COLORS.textMuted}
                    />
                    <Text style={styles.inputHelp}>Editable en cada préstamo; no altera créditos antiguos</Text>
                  </View>

                  <View style={[styles.inputGroup, { flex: 1 }]}>
                    <Text style={styles.inputLabel}>Plazo Sugerido (días)</Text>
                    <TextInput
                      style={styles.textInput}
                      value={defaultInstallmentsCountStr}
                      onChangeText={setDefaultInstallmentsCountStr}
                      keyboardType="numeric"
                      placeholder="30"
                      placeholderTextColor={COLORS.textMuted}
                    />
                    <Text style={styles.inputHelp}>Estándar: 24 - 30 cuotas</Text>
                  </View>
                </View>

                <View
                  style={{
                    backgroundColor: '#FFFBEB',
                    borderWidth: 1,
                    borderColor: '#FDE68A',
                    borderRadius: 12,
                    padding: 10,
                    marginBottom: 12,
                  }}
                >
                  <Text style={{ fontSize: 11, fontWeight: '800', color: '#92400E' }}>
                    Aviso de Parametrización Legal (Colombia)
                  </Text>
                  <Text style={{ fontSize: 10.5, color: '#78350F', marginTop: 2, lineHeight: 14 }}>
                    La oficina operadora es responsable de parametrizar tasas remuneratorias, moratorias y cargos conforme a la modalidad legal aplicable y la certificación vigente de la Superintendencia Financiera de Colombia. Los cambios en esta plantilla aplican únicamente a operaciones nuevas y nunca recalculan contratos ya originados.
                  </Text>
                </View>

                <View style={styles.inputGroup}>
                  <Text style={styles.inputLabel}>Días de Gracia para Mora</Text>
                  <TextInput
                    style={styles.textInput}
                    value={graceDaysStr}
                    onChangeText={setGraceDaysStr}
                    keyboardType="numeric"
                    placeholder="0"
                    placeholderTextColor={COLORS.textMuted}
                  />
                  <Text style={styles.inputHelp}>
                    Días de tolerancia antes de marcar la cuota como vencida (por defecto 0).
                  </Text>
                </View>

                <View style={styles.switchRow}>
                  <View style={{ flex: 1, marginRight: 12 }}>
                    <Text style={styles.switchTitle}>Excluir Domingos del Calendario</Text>
                    <Text style={styles.switchSub}>
                      No genera cuotas ni exige cobro los domingos.
                    </Text>
                  </View>
                  <Switch
                    value={excludeSundays}
                    onValueChange={setExcludeSundays}
                    trackColor={{ false: COLORS.border, true: COLORS.primary }}
                    thumbColor="#FFFFFF"
                  />
                </View>
              </View>
            )}

            {/* PESTAÑA 3: PERMISOS DE LAS RUTAS ("QUÉ COSAS SÍ, QUÉ COSAS NO") */}
            {activeTab === 'PERMISOS' && (
              <View style={styles.sectionContainer}>
                <Text style={styles.sectionHeaderTitle}>Controles y Restricciones Operativas</Text>
                <Text style={styles.sectionHeaderSub}>
                  Define las facultades de los cobradores cuando están en la calle.
                </Text>

                {/* 1. Desembolsar Préstamos en Calle */}
                <View style={styles.switchRow}>
                  <View style={{ flex: 1, marginRight: 12 }}>
                    <Text style={styles.switchTitle}>Permitir Desembolsar Nuevos Créditos</Text>
                    <Text style={styles.switchSub}>
                      Habilita al cobrador crear y entregar nuevos préstamos desde el móvil.
                    </Text>
                  </View>
                  <Switch
                    value={allowRouteNewLoans}
                    onValueChange={setAllowRouteNewLoans}
                    trackColor={{ false: COLORS.border, true: COLORS.primary }}
                    thumbColor="#FFFFFF"
                  />
                </View>

                {/* 2. Registrar Gastos de Ruta */}
                <View style={styles.switchRow}>
                  <View style={{ flex: 1, marginRight: 12 }}>
                    <Text style={styles.switchTitle}>Permitir Registrar Gastos de Ruta</Text>
                    <Text style={styles.switchSub}>
                      Habilita registrar combustible, viáticos o imprevistos de la moto.
                    </Text>
                  </View>
                  <Switch
                    value={allowCollectorExpenses}
                    onValueChange={setAllowCollectorExpenses}
                    trackColor={{ false: COLORS.border, true: COLORS.primary }}
                    thumbColor="#FFFFFF"
                  />
                </View>

                {/* 3. Reorganizar Orden de Visitas */}
                <View style={styles.switchRow}>
                  <View style={{ flex: 1, marginRight: 12 }}>
                    <Text style={styles.switchTitle}>Permitir Alterar Orden de Ruta</Text>
                    <Text style={styles.switchSub}>
                      Permite al cobrador cambiar la secuencia de visita de los clientes.
                    </Text>
                  </View>
                  <Switch
                    value={allowRouteReorder}
                    onValueChange={setAllowRouteReorder}
                    trackColor={{ false: COLORS.border, true: COLORS.primary }}
                    thumbColor="#FFFFFF"
                  />
                </View>

                {/* 4. Abonos Parciales */}
                <View style={styles.switchRow}>
                  <View style={{ flex: 1, marginRight: 12 }}>
                    <Text style={styles.switchTitle}>Permitir Abonos Parciales</Text>
                    <Text style={styles.switchSub}>
                      Permite recibir montos menores al valor completo de la cuota pactada.
                    </Text>
                  </View>
                  <Switch
                    value={allowPartialPayments}
                    onValueChange={setAllowPartialPayments}
                    trackColor={{ false: COLORS.border, true: COLORS.primary }}
                    thumbColor="#FFFFFF"
                  />
                </View>

                {/* Límites Monetarios */}
                <View style={styles.inputGroup}>
                  <Text style={styles.inputLabel}>Límite Máximo Préstamo Cliente Nuevo ($)</Text>
                  <TextInput
                    style={styles.textInput}
                    value={maxNewLoanLimitStr}
                    onChangeText={setMaxNewLoanLimitStr}
                    keyboardType="numeric"
                    placeholder="500000"
                    placeholderTextColor={COLORS.textMuted}
                  />
                  <Text style={styles.inputHelp}>
                    Tope que un cobrador puede desembolsar sin autorización previa de gerencia.
                  </Text>
                </View>
              </View>
            )}

            {/* PESTAÑA 4: GESTIÓN DE RUTAS Y CREDENCIALES */}
            {activeTab === 'RUTAS' && (
              <View style={styles.sectionContainer}>
                {routeFeedback && (
                  <View
                    style={{
                      padding: 12,
                      borderRadius: 12,
                      borderWidth: 1,
                      backgroundColor: routeFeedback.type === 'success' ? '#ECFDF5' : '#FEF2F2',
                      borderColor: routeFeedback.type === 'success' ? '#A7F3D0' : '#FECACA',
                    }}
                  >
                    <Text
                      style={{
                        fontFamily: FONT_FAMILY,
                        fontSize: 12,
                        fontWeight: '700',
                        color: routeFeedback.type === 'success' ? '#065F46' : '#B91C1C',
                      }}
                    >
                      {routeFeedback.text}
                    </Text>
                  </View>
                )}

                {/* 4.A: Credenciales del Administrador de la Oficina */}
                <View style={styles.newRouteCard}>
                  <Text style={styles.newRouteCardTitle}>
                    Administrador de la Oficina
                  </Text>

                  <View style={styles.inputRow}>
                    <View style={[styles.inputGroup, { flex: 1, marginRight: 8 }]}>
                      <Text style={styles.inputLabel}>Usuario Admin</Text>
                      <TextInput
                        style={styles.textInput}
                        value={adminUserEdit}
                        onChangeText={setAdminUserEdit}
                        placeholder="admin"
                        placeholderTextColor={COLORS.textMuted}
                        autoCapitalize="none"
                      />
                    </View>
                    <View style={[styles.inputGroup, { flex: 1 }]}>
                      <Text style={styles.inputLabel}>Nueva Clave Admin</Text>
                      <View style={{ flexDirection: 'row', alignItems: 'center' }}>
                        <TextInput
                          style={[styles.textInput, { flex: 1 }]}
                          value={adminPassEdit}
                          onChangeText={setAdminPassEdit}
                          placeholder="Vacío = mantener"
                          placeholderTextColor={COLORS.textMuted}
                          secureTextEntry={!showAdminPassEdit}
                          autoCapitalize="none"
                        />
                        <TouchableOpacity
                          onPress={() => setShowAdminPassEdit(!showAdminPassEdit)}
                          style={{ paddingHorizontal: 8 }}
                        >
                          {showAdminPassEdit ? (
                            <EyeOff size={15} color={COLORS.textSecondary} />
                          ) : (
                            <Eye size={15} color={COLORS.textSecondary} />
                          )}
                        </TouchableOpacity>
                      </View>
                    </View>
                  </View>

                  <TouchableOpacity
                    style={[styles.createRouteSubmitBtn, isSavingRouteCreds && { opacity: 0.6 }]}
                    disabled={isSavingRouteCreds}
                    onPress={handleSaveAdminCredentials}
                  >
                    <CheckCircle size={14} color="#FFFFFF" style={{ marginRight: 6 }} />
                    <Text style={styles.createRouteSubmitText}>
                      {isSavingRouteCreds ? 'Guardando en la nube...' : 'Guardar Credencial Admin'}
                    </Text>
                  </TouchableOpacity>
                </View>

                <View style={styles.routesHeaderRow}>
                  <View style={{ flex: 1 }}>
                    <Text style={styles.sectionHeaderTitle}>
                      Rutas Activas ({routesList.length})
                    </Text>
                    <Text style={styles.sectionHeaderSub}>
                      Cada cobrador entra con su usuario y el sistema identifica su ruta.
                    </Text>
                  </View>
                  <TouchableOpacity
                    style={styles.newRouteBtn}
                    onPress={() => setShowNewRouteForm(!showNewRouteForm)}
                  >
                    <Plus size={14} color="#FFFFFF" style={{ marginRight: 4 }} />
                    <Text style={styles.newRouteBtnText}>
                      {showNewRouteForm ? 'Cerrar' : '+ Nueva Ruta'}
                    </Text>
                  </TouchableOpacity>
                </View>

                {/* Formulario Ligero para Crear Nueva Ruta con Credenciales */}
                {showNewRouteForm && (
                  <View style={styles.newRouteCard}>
                    <Text style={styles.newRouteCardTitle}>Nueva Ruta de Cobro</Text>

                    <View style={styles.inputGroup}>
                      <Text style={styles.inputLabel}>Nombre de la Ruta</Text>
                      <TextInput
                        style={styles.textInput}
                        value={newRouteName}
                        onChangeText={setNewRouteName}
                        placeholder="Ej. Ruta 4 - Occidente"
                        placeholderTextColor={COLORS.textMuted}
                      />
                    </View>

                    <View style={styles.inputRow}>
                      <View style={[styles.inputGroup, { flex: 1, marginRight: 8 }]}>
                        <Text style={styles.inputLabel}>Usuario</Text>
                        <TextInput
                          style={styles.textInput}
                          value={newUsername}
                          onChangeText={setNewUsername}
                          placeholder="Ej. ruta4"
                          placeholderTextColor={COLORS.textMuted}
                          autoCapitalize="none"
                        />
                      </View>
                      <View style={[styles.inputGroup, { flex: 1 }]}>
                        <Text style={styles.inputLabel}>Clave</Text>
                        <TextInput
                          style={styles.textInput}
                          value={newPassword}
                          onChangeText={setNewPassword}
                          placeholder="Mínimo 6 caracteres"
                          placeholderTextColor={COLORS.textMuted}
                          autoCapitalize="none"
                        />
                      </View>
                    </View>

                    <Text style={{ fontSize: 10.5, color: '#0F766E', marginBottom: 8, fontStyle: 'italic' }}>
                      Al ingresar los clientes del taco de esta ruta, se generarán automáticamente su Administrativo, Cartera en Calle, Base Disponible y Papelería.
                    </Text>

                    <TouchableOpacity
                      style={styles.createRouteSubmitBtn}
                      onPress={handleCreateRouteWithCredentials}
                    >
                      <CheckCircle size={14} color="#FFFFFF" style={{ marginRight: 6 }} />
                      <Text style={styles.createRouteSubmitText}>Crear Ruta</Text>
                    </TouchableOpacity>
                  </View>
                )}

                {/* Listado Compacto de Rutas y Credenciales Activas */}
                {routesList.map((route, idx) => {
                  const assignedCollector =
                    usersList.find((u) => u.id === route.collectorId) ||
                    usersList.find(
                      (u) =>
                        (u.role === 'COBRADOR' || u.role === 'COLLECTOR') &&
                        (u.routeId === route.id || u.assignedRouteIds?.includes(route.id))
                    );
                  const username = assignedCollector?.username || 'Sin asignar';
                  const password = assignedCollector?.password || '';
                  const isPasswordRevealed = !!revealedPasswords[route.id];
                  const isEditingThis = editingRouteId === route.id;

                  return (
                    <View key={route.id} style={styles.routeItemCard}>
                      <View style={styles.routeItemTop}>
                        <View style={styles.routeBadge}>
                          <Text style={styles.routeBadgeText}>R{idx + 1}</Text>
                        </View>
                        <Text style={styles.routeItemTitle}>{route.name}</Text>
                        <TouchableOpacity
                          onPress={() =>
                            isEditingThis
                              ? setEditingRouteId(null)
                              : handleStartEditRoute(route, assignedCollector)
                          }
                          style={{
                            paddingHorizontal: 10,
                            paddingVertical: 4,
                            borderRadius: 8,
                            backgroundColor: '#E6F7F5',
                          }}
                        >
                          <Text style={{ fontSize: 11, fontWeight: '700', color: '#0D9488' }}>
                            {isEditingThis ? 'Cancelar' : 'Editar'}
                          </Text>
                        </TouchableOpacity>
                        {routesList.length > 1 && (
                          <TouchableOpacity
                            onPress={() => handleDeleteRouteItem(route)}
                            style={{
                              paddingHorizontal: 10,
                              paddingVertical: 4,
                              borderRadius: 8,
                              backgroundColor: '#FEF2F2',
                            }}
                          >
                            <Text style={{ fontSize: 11, fontWeight: '700', color: '#DC2626' }}>
                              Eliminar
                            </Text>
                          </TouchableOpacity>
                        )}
                      </View>

                      {isEditingThis ? (
                        <View style={{ gap: 8, marginTop: 4 }}>
                          <View style={styles.inputGroup}>
                            <Text style={styles.inputLabel}>Nombre de la Ruta</Text>
                            <TextInput
                              style={styles.textInput}
                              value={editRouteName}
                              onChangeText={(v) => {
                                setEditRouteName(v);
                                setEditCollectorName(v);
                              }}
                            />
                          </View>
                          <View style={styles.inputRow}>
                            <View style={[styles.inputGroup, { flex: 1, marginRight: 8 }]}>
                              <Text style={styles.inputLabel}>Usuario Cobrador</Text>
                              <TextInput
                                style={styles.textInput}
                                value={editUsername}
                                onChangeText={setEditUsername}
                                placeholder="Ej. cobrador1"
                                placeholderTextColor={COLORS.textMuted}
                                autoCapitalize="none"
                              />
                            </View>
                            <View style={[styles.inputGroup, { flex: 1 }]}>
                              <Text style={styles.inputLabel}>Nueva Clave</Text>
                              <TextInput
                                style={styles.textInput}
                                value={editPassword}
                                onChangeText={setEditPassword}
                                placeholder={
                                  assignedCollector?.password
                                    ? 'Vacío = conservar clave'
                                    : 'Mínimo 6 caracteres'
                                }
                                placeholderTextColor={COLORS.textMuted}
                                autoCapitalize="none"
                              />
                            </View>
                          </View>
                          <Text style={{ fontSize: 10.5, color: '#64748B', marginTop: -2 }}>
                            {assignedCollector?.password
                              ? 'Escribe una nueva contraseña (mín. 6 caracteres) o déjala vacía para mantener la actual.'
                              : 'Define una contraseña segura de mínimo 6 caracteres (no uses 123456, 000000 ni cobrador).'}
                          </Text>
                          <View style={styles.inputRow}>
                            <View style={[styles.inputGroup, { flex: 1, marginRight: 8 }]}>
                              <Text style={styles.inputLabel}>Administrativo de la Ruta ($ COP)</Text>
                              <TextInput
                                style={styles.textInput}
                                value={editTargetAdminStr}
                                onChangeText={(t) => setEditTargetAdminStr(t.replace(/\D/g, ''))}
                                keyboardType="numeric"
                              />
                            </View>
                            <View style={[styles.inputGroup, { flex: 1 }]}>
                              <Text style={styles.inputLabel}>Base Efectivo Inicial ($ COP)</Text>
                              <TextInput
                                style={styles.textInput}
                                value={editInitialCashBaseStr}
                                onChangeText={(t) => setEditInitialCashBaseStr(t.replace(/\D/g, ''))}
                                keyboardType="numeric"
                              />
                            </View>
                          </View>
                          <TouchableOpacity
                            style={[styles.createRouteSubmitBtn, isSavingRouteCreds && { opacity: 0.6 }]}
                            disabled={isSavingRouteCreds}
                            onPress={handleSaveEditedRoute}
                          >
                            <CheckCircle size={14} color="#FFFFFF" style={{ marginRight: 6 }} />
                            <Text style={styles.createRouteSubmitText}>
                              {isSavingRouteCreds ? 'Guardando en la nube...' : 'Guardar Cambios'}
                            </Text>
                          </TouchableOpacity>
                        </View>
                      ) : (
                        <View>
                          <View style={styles.credentialsBox}>
                            <View style={styles.credentialRow}>
                              <Text style={styles.credLabel}>USUARIO</Text>
                              <Text style={styles.credValue}>{username}</Text>
                              <Text style={[styles.credLabel, { width: 52, marginLeft: 10 }]}>
                                CLAVE
                              </Text>
                              <Text style={styles.credValue}>
                                {!password
                                  ? 'Sin definir'
                                  : isPasswordRevealed
                                  ? isHashedPassword(password)
                                    ? 'Protegida (usa Editar)'
                                    : password
                                  : '••••••'}
                              </Text>
                              <TouchableOpacity
                                onPress={() => togglePasswordVisibility(route.id)}
                                style={styles.eyeBtnSmall}
                              >
                                {isPasswordRevealed ? (
                                  <EyeOff size={14} color={COLORS.textSecondary} />
                                ) : (
                                  <Eye size={14} color={COLORS.textSecondary} />
                                )}
                              </TouchableOpacity>
                            </View>
                          </View>

                          {/* Balance Financiero de la Ruta: Administrativo vs Cartera en Calle vs Base */}
                          {(() => {
                            const routeLoans = localStore
                              .getLoans()
                              .filter((l) => l.routeId === route.id && l.status === 'ACTIVE');
                            const rtMetrics = localStore.getDailyRouteMetrics(getLocalTodayStr(), route.id);
                            const carteraCalle = rtMetrics.activeCapitalInStreet;
                            const targetAdmin = rtMetrics.totalAdministrativeCapital;
                            const baseDisponible = rtMetrics.cashAvailableInHand;

                            return (
                              <View
                                style={{
                                  marginTop: 8,
                                  padding: 10,
                                  backgroundColor: '#F8FAFC',
                                  borderRadius: 10,
                                  borderWidth: 1,
                                  borderColor: '#E2E8F0',
                                  gap: 4,
                                }}
                              >
                                <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' }}>
                                  <Text style={{ fontSize: 11, fontWeight: '700', color: '#475569' }}>
                                    Administrativo Asignado:
                                  </Text>
                                  <Text style={{ fontSize: 12, fontWeight: '800', color: COLORS.textPrimary }}>
                                    {formatCOP(targetAdmin)}
                                  </Text>
                                </View>
                                <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' }}>
                                  <Text style={{ fontSize: 11, fontWeight: '700', color: '#475569' }}>
                                    Cartera en Calle ({routeLoans.length} créditos):
                                  </Text>
                                  <Text style={{ fontSize: 12, fontWeight: '800', color: '#0F766E' }}>
                                    {formatCOP(carteraCalle)}
                                  </Text>
                                </View>
                                <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center' }}>
                                  <Text style={{ fontSize: 11, fontWeight: '700', color: '#475569' }}>
                                    Base Disponible para Prestar:
                                  </Text>
                                  <Text style={{ fontSize: 12, fontWeight: '800', color: '#0284C7' }}>
                                    {formatCOP(baseDisponible)}
                                  </Text>
                                </View>
                                <Text style={{ fontSize: 10, color: '#64748B', marginTop: 2, fontStyle: 'italic' }}>
                                  Al ingresar los clientes uno a uno, el sistema calcula la Base automáticamente: Administrativo - Cartera en Calle.
                                </Text>
                              </View>
                            );
                          })()}
                        </View>
                      )}
                    </View>
                  );
                })}
              </View>
            )}

            {/* PESTAÑA 5: COPIA DE SEGURIDAD Y RESPALDO OFFLINE */}
            {activeTab === 'BACKUP' && (
              <View style={styles.sectionContainer}>
                <View style={styles.backupHeaderCard}>
                  <HardDrive size={24} color="#2563eb" style={{ marginBottom: 6 }} />
                  <Text style={styles.backupHeaderTitle}>
                    Copia de Seguridad y Migración Offline
                  </Text>
                  <Text style={styles.backupHeaderSub}>
                    Permite exportar todos los clientes, créditos, cuotas, cobros y auditoría a un archivo JSON o restaurar un respaldo previo sin conexión a internet.
                  </Text>
                </View>

                {/* Resumen de registros */}
                <View style={styles.backupStatsGrid}>
                  <View style={styles.backupStatBox}>
                    <Text style={styles.backupStatNumber}>{localStore.getCustomers().length}</Text>
                    <Text style={styles.backupStatLabel}>Clientes</Text>
                  </View>
                  <View style={styles.backupStatBox}>
                    <Text style={styles.backupStatNumber}>{localStore.getLoans().length}</Text>
                    <Text style={styles.backupStatLabel}>Créditos</Text>
                  </View>
                  <View style={styles.backupStatBox}>
                    <Text style={styles.backupStatNumber}>{localStore.getPayments().length}</Text>
                    <Text style={styles.backupStatLabel}>Abonos</Text>
                  </View>
                  <View style={styles.backupStatBox}>
                    <Text style={styles.backupStatNumber}>{localStore.getAuditLogs().length}</Text>
                    <Text style={styles.backupStatLabel}>Auditorías</Text>
                  </View>
                </View>

                {/* Botón Exportar */}
                <TouchableOpacity
                  style={styles.exportBackupBtn}
                  activeOpacity={0.8}
                  onPress={handleExportBackup}
                >
                  <Download size={18} color="#ffffff" style={{ marginRight: 8 }} />
                  <Text style={styles.exportBackupBtnText}>
                    Descargar Copia de Seguridad (.json)
                  </Text>
                </TouchableOpacity>

                <TouchableOpacity
                  style={[
                    styles.exportBackupBtn,
                    { backgroundColor: '#1E3A8A', marginTop: 10 },
                  ]}
                  activeOpacity={0.8}
                  onPress={handleCopyBackup}
                >
                  <FileText size={18} color="#ffffff" style={{ marginRight: 8 }} />
                  <Text style={styles.exportBackupBtnText}>
                    Copiar Respaldo JSON Completo
                  </Text>
                </TouchableOpacity>

                <TouchableOpacity
                  style={[
                    styles.exportBackupBtn,
                    { backgroundColor: '#15803d', marginTop: 10 },
                  ]}
                  activeOpacity={0.8}
                  onPress={async () => {
                    const dateStr = getLocalTodayStr();
                    const csv = localStore.generateAccountingReportCSV(dateStr);
                    const filename = `reporte_contable_cartera_${dateStr}.csv`;
                    if (Platform.OS === 'web' && typeof document !== 'undefined') {
                      const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
                      const url = URL.createObjectURL(blob);
                      const a = document.createElement('a');
                      a.href = url;
                      a.download = filename;
                      document.body.appendChild(a);
                      a.click();
                      document.body.removeChild(a);
                      URL.revokeObjectURL(url);
                      window.alert('Reporte Contable Excel (.csv) descargado exitosamente.');
                    } else {
                      await Share.share({ title: filename, message: csv });
                    }
                  }}
                >
                  <FileText size={18} color="#ffffff" style={{ marginRight: 8 }} />
                  <Text style={styles.exportBackupBtnText}>
                    Exportar Reporte Contable Excel (.csv)
                  </Text>
                </TouchableOpacity>

                {/* Fase 3: Compactar y Archivar Cuotas de Créditos Cerrados */}
                <TouchableOpacity
                  style={[
                    styles.exportBackupBtn,
                    { backgroundColor: '#0F766E', marginTop: 10 },
                  ]}
                  activeOpacity={0.8}
                  onPress={async () => {
                    const res = await localStore.archiveCompletedHistory(0);
                    onSuccess();
                    const msg =
                      res.archivedInstallmentsCount > 0
                        ? `Memoria optimizada: se archivaron ${res.archivedInstallmentsCount} cuotas históricas de ${res.closedLoansCount} créditos cerrados sin alterar Administrativo, Base ni Papelería.`
                        : 'La memoria ya se encuentra optimizada (0 cuotas cerradas pendientes de archivar).';
                    if (Platform.OS === 'web') {
                      window.alert(msg);
                    } else {
                      Alert.alert('Optimización de Memoria', msg);
                    }
                  }}
                >
                  <Layers size={18} color="#ffffff" style={{ marginRight: 8 }} />
                  <Text style={styles.exportBackupBtnText}>
                    Optimizar Memoria y Archivar Créditos Cerrados
                  </Text>
                </TouchableOpacity>

                {/* Fase 5: Sincronización Multi-Dispositivo en Tiempo Real */}
                <View
                  style={{
                    marginTop: 12,
                    padding: 12,
                    borderRadius: 12,
                    backgroundColor: '#F0F9FF',
                    borderWidth: 1,
                    borderColor: '#BAE6FD',
                    gap: 8,
                  }}
                >
                  <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6 }}>
                    <Wifi size={16} color="#0284C7" />
                    <Text style={{ fontSize: 13, fontWeight: '800', color: '#0C4A6E' }}>
                      Sincronización Multi-Dispositivo (PC Oficina / Nube)
                    </Text>
                  </View>
                  <Text style={{ fontSize: 11, color: '#0369A1' }}>
                    Conecta el teléfono del cobrador con el PC de Oficina (JavaFX puerto 8765) o servidor remoto con cola Offline-First automática:
                  </Text>
                  <TextInput
                    style={styles.textInput}
                    value={officeServerUrl}
                    onChangeText={(t) => setOfficeServerUrl(t)}
                    placeholder="http://192.168.1.10:8765"
                    placeholderTextColor={COLORS.textMuted}
                    autoCapitalize="none"
                  />
                  <TouchableOpacity
                    style={[
                      styles.exportBackupBtn,
                      { backgroundColor: '#0284C7', marginTop: 2, paddingVertical: 10 },
                    ]}
                    onPress={async () => {
                      const targetUrl = (officeServerUrl || 'http://192.168.1.10:8765').trim();
                      await localStore.updateOfficeConfig({ officeServerUrl: targetUrl });
                      const explicitLanUrl =
                        targetUrl && targetUrl !== 'http://192.168.1.10:8765' ? targetUrl : undefined;
                      const ok = await cloudSyncEngine.syncBidirectional(explicitLanUrl);
                      hydrateFormFromStore();
                      onSuccess();
                      const status = cloudSyncEngine.getStatus();
                      if (Platform.OS === 'web') {
                        window.alert(status.message);
                      } else {
                        Alert.alert(ok ? 'Sincronización Exitosa' : 'Modo Offline', status.message);
                      }
                    }}
                  >
                    <RefreshCw size={15} color="#FFFFFF" style={{ marginRight: 6 }} />
                    <Text style={styles.exportBackupBtnText}>
                      Sincronizar Ahora (Enviar Cobros y Recibir Cartera)
                    </Text>
                  </TouchableOpacity>
                </View>

                <View style={styles.backupDivider} />

                {/* Sección Restaurar */}
                <Text style={styles.restoreSectionTitle}>Restaurar Copia de Seguridad</Text>
                <Text style={styles.restoreSectionSub}>
                  Cargue el archivo .json descargado desde otro dispositivo (ej. PC → iPhone) o pegue el contenido JSON:
                </Text>

                {Platform.OS === 'web' && (
                  <TouchableOpacity
                    style={[
                      styles.exportBackupBtn,
                      { backgroundColor: '#0F766E', marginBottom: 12 },
                      isRestoring && { opacity: 0.6 },
                    ]}
                    activeOpacity={0.8}
                    onPress={handleRestoreFromFileWeb}
                    disabled={isRestoring}
                  >
                    <Upload size={18} color="#ffffff" style={{ marginRight: 8 }} />
                    <Text style={styles.exportBackupBtnText}>
                      {isRestoring ? 'Restaurando...' : 'Cargar Archivo de Respaldo (.json)'}
                    </Text>
                  </TouchableOpacity>
                )}

                <TextInput
                  style={styles.restoreTextInput}
                  value={restoreJsonInput}
                  onChangeText={setRestoreJsonInput}
                  placeholder='{"version": "1.0", "customers": [...], ...}'
                  placeholderTextColor={COLORS.textMuted}
                  multiline
                  numberOfLines={4}
                />

                <TouchableOpacity
                  style={[styles.restoreBtn, isRestoring && { opacity: 0.6 }]}
                  activeOpacity={0.8}
                  onPress={handleRestoreBackup}
                  disabled={isRestoring}
                >
                  <Upload size={16} color="#ffffff" style={{ marginRight: 6 }} />
                  <Text style={styles.restoreBtnText}>
                    {isRestoring ? 'Restaurando...' : 'Restaurar Copia de Seguridad'}
                  </Text>
                </TouchableOpacity>

                <View style={styles.backupDivider} />

                {/* Zona de Limpieza para Inicio de Cartera Real */}
                <Text style={styles.restoreSectionTitle}>Inicio Limpio de Cartera</Text>
                <Text style={styles.restoreSectionSub}>
                  Limpia todos los clientes, préstamos y movimientos para dejar la cartera 100% en blanco, lista para registrar los clientes reales uno a uno:
                </Text>
                <TouchableOpacity
                  style={{
                    flexDirection: 'row',
                    alignItems: 'center',
                    justifyContent: 'center',
                    backgroundColor: '#FEF2F2',
                    borderWidth: 1,
                    borderColor: '#FECACA',
                    paddingVertical: 10,
                    paddingHorizontal: 14,
                    borderRadius: 12,
                    marginBottom: 12,
                  }}
                  activeOpacity={0.8}
                  onPress={async () => {
                    const executeClear = async () => {
                      await localStore.clearPortfolioToEmpty();
                      onSuccess();
                      onClose();
                      if (Platform.OS === 'web') {
                        window.alert('La cartera ha sido reiniciada en blanco ($0). Ya puedes comenzar a registrar tus clientes uno a uno.');
                      } else {
                        Alert.alert(
                          'Cartera Limpia',
                          'La cartera ha sido reiniciada en blanco ($0). Ya puedes comenzar a registrar tus clientes uno a uno.'
                        );
                      }
                    };

                    if (Platform.OS === 'web') {
                      const ok = window.confirm('¿Iniciar Cartera Limpia?\n\nEsta acción eliminará todos los clientes y créditos actuales para dejar la cartera en blanco ($0), lista para ingresar tus clientes reales.');
                      if (ok) executeClear();
                    } else {
                      Alert.alert(
                        '¿Iniciar Cartera Limpia?',
                        'Esta acción eliminará todos los clientes y créditos actuales para dejar la cartera en blanco ($0), lista para ingresar tus clientes reales.',
                        [
                          { text: 'Cancelar', style: 'cancel' },
                          { text: 'Sí, Iniciar Limpia', style: 'destructive', onPress: executeClear },
                        ]
                      );
                    }
                  }}
                >
                  <RotateCcw size={14} color="#DC2626" style={{ marginRight: 6 }} />
                  <Text style={{ fontSize: 12, fontWeight: '800', color: '#DC2626' }}>
                    Iniciar Cartera Limpia ($0)
                  </Text>
                </TouchableOpacity>
              </View>
            )}
          </ScrollView>

          {/* Footer de Acciones */}
          <View style={styles.footer}>
            <TouchableOpacity style={styles.resetBtn} onPress={handleResetDefaults}>
              <RotateCcw size={14} color={COLORS.textSecondary} style={{ marginRight: 4 }} />
              <Text style={styles.resetBtnText}>Valores Estándar</Text>
            </TouchableOpacity>

            <TouchableOpacity
              style={[styles.saveBtn, isSaving && { opacity: 0.6 }]}
              onPress={handleSave}
              disabled={isSaving}
            >
              <CheckCircle size={16} color="#ffffff" style={{ marginRight: 6 }} />
              <Text style={styles.saveBtnText}>
                {isSaving ? 'Guardando...' : 'Guardar Configuración'}
              </Text>
            </TouchableOpacity>
          </View>
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
};

const styles = StyleSheet.create({
  overlay: {
    flex: 1,
    backgroundColor: 'rgba(15, 23, 42, 0.65)',
    justifyContent: 'flex-end',
  },
  sheet: {
    backgroundColor: COLORS.bgPrimary,
    borderTopLeftRadius: 24,
    borderTopRightRadius: 24,
    height: Platform.OS === 'web' ? '90%' : '92%',
    maxHeight: '94%',
    flexDirection: 'column',
    overflow: 'hidden',
  },
  sheetHandle: {
    width: 36,
    height: 4,
    backgroundColor: COLORS.border,
    borderRadius: 2,
    alignSelf: 'center',
    marginTop: 10,
    marginBottom: 8,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 20,
    paddingVertical: 12,
    borderBottomWidth: 1,
    borderBottomColor: COLORS.microBorder,
  },
  headerTitleRow: {
    flexDirection: 'row',
    alignItems: 'center',
    flex: 1,
    minWidth: 0,
    marginRight: 10,
  },
  headerIconCircle: {
    width: 36,
    height: 36,
    borderRadius: 18,
    backgroundColor: COLORS.primaryLight,
    alignItems: 'center',
    justifyContent: 'center',
    marginRight: 12,
    borderWidth: 1,
    borderColor: COLORS.primaryBorder,
  },
  title: {
    fontFamily: FONT_FAMILY,
    fontSize: 16,
    fontWeight: '900',
    color: COLORS.textPrimary,
  },
  subtitle: {
    fontFamily: FONT_FAMILY,
    fontSize: 11,
    color: COLORS.textSecondary,
    fontWeight: '600',
    marginTop: 1,
  },
  closeBtn: {
    width: 32,
    height: 32,
    borderRadius: 16,
    backgroundColor: COLORS.surfaceSoft,
    alignItems: 'center',
    justifyContent: 'center',
    flexShrink: 0,
  },
  tabBarWrapper: {
    backgroundColor: '#F8FAFC',
    borderBottomWidth: 1,
    borderBottomColor: '#E2E8F0',
  },
  tabBarScroll: {
    maxHeight: 52,
  },
  tabBar: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 12,
    paddingVertical: 8,
    gap: 8,
  },
  tabBtn: {
    paddingVertical: 7,
    paddingHorizontal: 14,
    borderRadius: 20,
    backgroundColor: '#FFFFFF',
    borderWidth: 1,
    borderColor: '#CBD5E1',
    alignItems: 'center',
    justifyContent: 'center',
  },
  tabBtnActive: {
    backgroundColor: '#0D9488',
    borderColor: '#0D9488',
  },
  tabText: {
    fontFamily: FONT_FAMILY,
    fontSize: 12,
    fontWeight: '700',
    color: '#475569',
    includeFontPadding: false,
  },
  tabTextActive: {
    color: '#FFFFFF',
    fontWeight: '800',
  },
  body: {
    flex: 1,
    minHeight: 0,
  },
  bodyContent: {
    paddingHorizontal: 20,
    paddingTop: 14,
    paddingBottom: 48,
  },
  sectionContainer: {
    gap: 12,
    paddingBottom: 20,
  },
  sectionHeaderTitle: {
    fontFamily: FONT_FAMILY,
    fontSize: 14,
    fontWeight: '800',
    color: COLORS.textPrimary,
  },
  sectionHeaderSub: {
    fontFamily: FONT_FAMILY,
    fontSize: 11,
    color: COLORS.textSecondary,
    marginBottom: 4,
  },
  inputGroup: {
    gap: 4,
    minWidth: 0,
  },
  inputRow: {
    flexDirection: 'row',
    alignItems: 'flex-end',
  },
  inputLabel: {
    fontFamily: FONT_FAMILY,
    fontSize: 11.5,
    fontWeight: '800',
    color: COLORS.textPrimary,
  },
  inputHelp: {
    fontFamily: FONT_FAMILY,
    fontSize: 10,
    color: COLORS.textMuted,
    fontWeight: '500',
    marginTop: 2,
  },
  textInput: {
    backgroundColor: COLORS.bgSecondary,
    borderRadius: 12,
    borderWidth: 1,
    borderColor: COLORS.inputBorder,
    paddingHorizontal: 12,
    paddingVertical: 9,
    fontFamily: FONT_FAMILY,
    fontSize: 13,
    color: COLORS.textPrimary,
    fontWeight: '600',
    minWidth: 0,
    width: '100%',
  },
  highlightSwitchCard: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    backgroundColor: 'rgba(56, 189, 248, 0.08)',
    padding: 14,
    borderRadius: 14,
    borderWidth: 1.5,
    borderColor: 'rgba(56, 189, 248, 0.3)',
    marginTop: 2,
  },
  switchRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    backgroundColor: COLORS.bgSecondary,
    padding: 12,
    borderRadius: 14,
    borderWidth: 1,
    borderColor: COLORS.microBorder,
    marginTop: 4,
  },
  switchTitle: {
    fontFamily: FONT_FAMILY,
    fontSize: 12.5,
    fontWeight: '800',
    color: COLORS.textPrimary,
  },
  switchSub: {
    fontFamily: FONT_FAMILY,
    fontSize: 10.5,
    color: COLORS.textSecondary,
    fontWeight: '500',
    marginTop: 2,
  },
  routesHeaderRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: 6,
  },
  newRouteBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    backgroundColor: '#0D9488',
    paddingHorizontal: 12,
    paddingVertical: 6,
    borderRadius: 10,
  },
  newRouteBtnText: {
    color: '#FFFFFF',
    fontFamily: FONT_FAMILY,
    fontSize: 11.5,
    fontWeight: '800',
  },
  newRouteCard: {
    backgroundColor: '#FFFFFF',
    borderRadius: 14,
    padding: 13,
    borderWidth: 1,
    borderColor: '#CCFBF1',
    gap: 8,
    marginBottom: 8,
  },
  newRouteCardTitle: {
    fontFamily: FONT_FAMILY,
    fontSize: 12.5,
    fontWeight: '800',
    color: '#0F766E',
  },
  createRouteSubmitBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    backgroundColor: '#0D9488',
    borderRadius: 10,
    paddingVertical: 9,
    marginTop: 2,
  },
  createRouteSubmitText: {
    color: '#FFFFFF',
    fontFamily: FONT_FAMILY,
    fontSize: 12,
    fontWeight: '700',
  },
  routeItemCard: {
    backgroundColor: '#FFFFFF',
    borderRadius: 14,
    padding: 12,
    borderWidth: 1,
    borderColor: '#E2E8F0',
    gap: 8,
    marginBottom: 4,
  },
  routeItemTop: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
  },
  routeBadge: {
    backgroundColor: '#E6F7F5',
    paddingHorizontal: 8,
    paddingVertical: 2,
    borderRadius: 6,
  },
  routeBadgeText: {
    color: '#0D9488',
    fontFamily: FONT_FAMILY,
    fontSize: 10,
    fontWeight: '800',
  },
  routeItemTitle: {
    fontFamily: FONT_FAMILY,
    fontSize: 13,
    fontWeight: '800',
    color: COLORS.textPrimary,
    flex: 1,
  },
  activeDot: {
    width: 6,
    height: 6,
    borderRadius: 3,
    backgroundColor: COLORS.success,
  },
  activeStatusText: {
    fontFamily: FONT_FAMILY,
    fontSize: 10.5,
    fontWeight: '700',
    color: COLORS.success,
  },
  routeCollectorName: {
    fontFamily: FONT_FAMILY,
    fontSize: 11.5,
    color: COLORS.textSecondary,
  },
  credentialsBox: {
    backgroundColor: '#F8FAFC',
    borderRadius: 10,
    paddingVertical: 8,
    paddingHorizontal: 10,
    borderWidth: 1,
    borderColor: '#E2E8F0',
  },
  credentialRow: {
    flexDirection: 'row',
    alignItems: 'center',
  },
  credLabel: {
    fontFamily: FONT_FAMILY,
    fontSize: 9.5,
    fontWeight: '800',
    color: '#64748B',
    width: 58,
  },
  credValue: {
    fontSize: 12,
    fontWeight: '800',
    color: '#0F766E',
    fontFamily: 'monospace',
    flex: 1,
  },
  eyeBtnSmall: {
    padding: 4,
  },
  routeItemFooterHint: {
    fontFamily: FONT_FAMILY,
    fontSize: 10,
    color: COLORS.textMuted,
    fontStyle: 'italic',
  },
  footer: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 20,
    paddingTop: 12,
    borderTopWidth: 1,
    borderTopColor: COLORS.microBorder,
    gap: 10,
  },
  resetBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingVertical: 10,
    paddingHorizontal: 12,
    borderRadius: 12,
    backgroundColor: COLORS.surfaceSoft,
    borderWidth: 1,
    borderColor: COLORS.microBorder,
  },
  resetBtnText: {
    fontFamily: FONT_FAMILY,
    fontSize: 11,
    fontWeight: '700',
    color: COLORS.textSecondary,
  },
  saveBtn: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    backgroundColor: '#0D9488',
    paddingVertical: 12,
    borderRadius: 14,
  },
  saveBtnText: {
    color: '#ffffff',
    fontFamily: FONT_FAMILY,
    fontSize: 13.5,
    fontWeight: '800',
  },
  backupHeaderCard: {
    backgroundColor: '#eff6ff',
    borderWidth: 1,
    borderColor: '#bfdbfe',
    borderRadius: 14,
    padding: 16,
    alignItems: 'center',
    marginBottom: 16,
  },
  backupHeaderTitle: {
    fontFamily: FONT_FAMILY,
    fontSize: 15,
    fontWeight: '800',
    color: '#1d4ed8',
    marginBottom: 4,
    textAlign: 'center',
  },
  backupHeaderSub: {
    fontFamily: FONT_FAMILY,
    fontSize: 12,
    color: '#3b82f6',
    textAlign: 'center',
    lineHeight: 17,
  },
  backupStatsGrid: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    marginBottom: 16,
    gap: 8,
  },
  backupStatBox: {
    flex: 1,
    backgroundColor: COLORS.bgSecondary,
    borderWidth: 1,
    borderColor: COLORS.microBorder,
    borderRadius: 12,
    paddingVertical: 12,
    alignItems: 'center',
  },
  backupStatNumber: {
    fontFamily: FONT_FAMILY,
    fontSize: 18,
    fontWeight: '900',
    color: COLORS.textPrimary,
  },
  backupStatLabel: {
    fontFamily: FONT_FAMILY,
    fontSize: 10,
    fontWeight: '700',
    color: COLORS.textSecondary,
    marginTop: 2,
  },
  exportBackupBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    backgroundColor: '#2563eb',
    paddingVertical: 12,
    paddingHorizontal: 16,
    borderRadius: 12,
    marginBottom: 16,
  },
  exportBackupBtnText: {
    color: '#ffffff',
    fontFamily: FONT_FAMILY,
    fontSize: 13,
    fontWeight: '800',
  },
  backupDivider: {
    height: 1,
    backgroundColor: COLORS.microBorder,
    marginBottom: 16,
  },
  restoreSectionTitle: {
    fontFamily: FONT_FAMILY,
    fontSize: 13,
    fontWeight: '800',
    color: COLORS.textPrimary,
    marginBottom: 4,
  },
  restoreSectionSub: {
    fontFamily: FONT_FAMILY,
    fontSize: 11.5,
    color: COLORS.textSecondary,
    marginBottom: 10,
    lineHeight: 16,
  },
  restoreTextInput: {
    backgroundColor: COLORS.bgSecondary,
    borderWidth: 1,
    borderColor: COLORS.microBorder,
    borderRadius: 12,
    padding: 10,
    fontSize: 11,
    color: COLORS.textPrimary,
    minHeight: 80,
    textAlignVertical: 'top',
    marginBottom: 12,
    fontFamily: Platform.OS === 'ios' ? 'Menlo' : 'monospace',
  },
  restoreBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    backgroundColor: '#0f172a',
    paddingVertical: 11,
    paddingHorizontal: 16,
    borderRadius: 12,
    marginBottom: 20,
  },
  restoreBtnText: {
    color: '#ffffff',
    fontFamily: FONT_FAMILY,
    fontSize: 12.5,
    fontWeight: '800',
  },

  capFormulaCard: {
    backgroundColor: '#0F172A',
    borderRadius: 14,
    padding: 14,
    marginBottom: 4,
  },
  capFormulaBadge: {
    fontFamily: FONT_FAMILY,
    fontSize: 10,
    fontWeight: '900',
    color: '#38BDF8',
    letterSpacing: 0.5,
  },
  capFormulaTitle: {
    fontFamily: FONT_FAMILY,
    fontSize: 14,
    fontWeight: '900',
    color: '#FFFFFF',
    marginBottom: 6,
  },
  capFormulaDescription: {
    fontFamily: FONT_FAMILY,
    fontSize: 11,
    color: '#94A3B8',
    lineHeight: 16,
  },
  capGlobalCard: {
    backgroundColor: '#F8FAFC',
    borderRadius: 14,
    padding: 14,
    borderWidth: 1,
    borderColor: '#E2E8F0',
  },
  capGlobalTitle: {
    fontFamily: FONT_FAMILY,
    fontSize: 11,
    fontWeight: '800',
    color: '#475569',
    marginBottom: 10,
    letterSpacing: 0.5,
  },
  capGlobalGrid: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  capGlobalCol: {
    flex: 1,
    backgroundColor: '#FFFFFF',
    borderRadius: 10,
    padding: 10,
    borderWidth: 1,
    borderColor: '#E2E8F0',
    alignItems: 'center',
  },
  capGlobalLabel: {
    fontFamily: FONT_FAMILY,
    fontSize: 9.5,
    fontWeight: '800',
    color: '#475569',
    marginBottom: 4,
  },
  capGlobalValue: {
    fontFamily: FONT_FAMILY,
    fontSize: 12.5,
    fontWeight: '900',
    color: '#0F172A',
  },
  capGlobalHint: {
    fontFamily: FONT_FAMILY,
    fontSize: 9,
    color: '#64748B',
    marginTop: 2,
  },
  capGlobalOperator: {
    fontFamily: FONT_FAMILY,
    fontSize: 16,
    fontWeight: '900',
    color: '#94A3B8',
    paddingHorizontal: 4,
  },
  routeCapConfigCard: {
    backgroundColor: '#FFFFFF',
    borderRadius: 14,
    padding: 14,
    borderWidth: 1,
    borderColor: '#E2E8F0',
    gap: 10,
    shadowColor: '#000',
    shadowOpacity: 0.04,
    shadowOffset: { width: 0, height: 2 },
    shadowRadius: 6,
    elevation: 2,
  },
  routeCapCardHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  routeCapName: {
    fontFamily: FONT_FAMILY,
    fontSize: 14,
    fontWeight: '800',
    color: COLORS.textPrimary,
  },
  routeCapPill: {
    backgroundColor: '#EFF6FF',
    paddingHorizontal: 6,
    paddingVertical: 2,
    borderRadius: 6,
  },
  routeCapPillText: {
    fontFamily: FONT_FAMILY,
    fontSize: 10,
    fontWeight: '800',
    color: '#2563EB',
  },
  routeCapCollector: {
    fontFamily: FONT_FAMILY,
    fontSize: 11,
    color: COLORS.textSecondary,
    marginTop: 2,
  },
  routeCapTriadRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    backgroundColor: '#F8FAFC',
    borderRadius: 10,
    padding: 10,
    borderWidth: 1,
    borderColor: '#E2E8F0',
  },
  routeCapTriadCol: {
    flex: 1,
    alignItems: 'center',
  },
  routeCapTriadColLabel: {
    fontFamily: FONT_FAMILY,
    fontSize: 9,
    fontWeight: '800',
    color: '#64748B',
    marginBottom: 2,
  },
  routeCapTriadColVal: {
    fontFamily: FONT_FAMILY,
    fontSize: 12,
    fontWeight: '900',
    color: '#0F172A',
  },
  routeCapTriadColSub: {
    fontFamily: FONT_FAMILY,
    fontSize: 8.5,
    color: '#94A3B8',
    marginTop: 1,
  },
  routeCapTriadOp: {
    fontFamily: FONT_FAMILY,
    fontSize: 14,
    fontWeight: '900',
    color: '#94A3B8',
    paddingHorizontal: 3,
  },
  presetsRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 6,
    marginTop: 6,
  },
  presetPill: {
    backgroundColor: '#F1F5F9',
    paddingHorizontal: 8,
    paddingVertical: 4,
    borderRadius: 6,
    borderWidth: 1,
    borderColor: '#E2E8F0',
  },
  presetPillText: {
    fontFamily: FONT_FAMILY,
    fontSize: 10.5,
    fontWeight: '700',
    color: '#334155',
  },
  routeCapSaveBtn: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    backgroundColor: '#0D9488',
    paddingVertical: 10,
    borderRadius: 10,
    marginTop: 4,
  },
  routeCapSaveBtnText: {
    fontFamily: FONT_FAMILY,
    fontSize: 12,
    fontWeight: '800',
    color: '#FFFFFF',
  },
});
