# Corrección de base automática
2027-01-01 · base-automatica-cierre · [Evaluación](assessment.md)

SettlementManagementView y WhatsAppReceiptUtil eliminan el retiro al sellar. SettlementUseCase conserva el recaudo diario y usa CollectionSessionRepository para trasladar el arqueo de la última jornada de ruta más movimientos posteriores e inyecciones del día. Los retiros históricos ligados al cierre se descuentan una vez. Sin migraciones ni cambios en cierres guardados.

Pruebas adaptadas en SettlementOpeningBaseTest, Phase2FinancialRemediationTest, OfficialReceiptTest y las dos suites de paridad. Verificar diferencias, salto de fechas y recaudos. Para revertir, restaurar estos cambios de código y pruebas juntos.

Móvil y web 1.2.51 eliminan el segundo egreso en local-store y el selector en SettlementModal. Se conservan los retiros históricos y se trasladan los ajustes de apertura por ruta.
