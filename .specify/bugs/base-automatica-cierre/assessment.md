# Base automática al cierre
2027-01-01 · base-automatica-cierre · Severidad alta

## Reproducción
Registrar recaudo y abrir la liquidación de JavaFX. SettlementManagementView ofrece retirar a oficina de nuevo y menciona sábado. Cerrar una base manual y consultar la apertura siguiente.

## Causa y alcance
SettlementUseCase descuenta recaudos del día pero admite crear otro egreso al sellar. La apertura reconstruye movimientos sin tomar el arqueo cerrado. Riesgo de duplicar retiros o perder diferencias justificadas.

## Corrección y pruebas
Eliminar el selector y el segundo retiro. Arrastrar el último cierre por ruta, preservar retiros históricos y movimientos posteriores. Verificar recaudo, papelería y base manual con pruebas de integración. La captura móvil sirve como referencia para JavaFX.

Ampliación a móvil y web por petición expresa. SettlementModal y local-store permiten duplicar el recaudo. Comprobar retiros parciales, totales y base separada de papelería.
