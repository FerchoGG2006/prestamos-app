# Reparación del escáner
2027-01-01 · [Evaluación](assessment.md)

En desktop-ci.yml se fija Trivy v0.36.0 al commit verificado ed142fd0673e97e23eac54620cfb913e5ce36c25. Se mantienen los análisis de dependencias, secretos y configuración. npm audit distingue fallos técnicos de hallazgos informativos y publica enlaces en el resumen. Windows prepara Node 22 y las dependencias del archivo de bloqueo antes de JUnit.

Validación local con análisis YAML, git diff --check y simulación de npm ci. Para revertir, restaurar la revisión anterior del workflow teniendo en cuenta que su referencia Trivy no se resuelve.
