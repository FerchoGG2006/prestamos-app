# GitHub Actions no inicia Trivy
2027-01-01 · github-security-scan · Alta

En la ejecución 53211742639 GitHub no resuelve aquasecurity/trivy-action@0.28.0. El trabajo de seguridad falla antes de analizar el repositorio. El trabajo de Windows invoca test-desktop-roundtrip.cjs sin instalar TypeScript. Los trabajos no comparten dependencias.

Usar un commit verificado de Trivy, conservar los detectores y la política de hallazgos, instalar las dependencias bloqueadas del motor móvil en Windows y verificar todos los trabajos en main. Distinguir errores de ejecución de avisos de dependencias.
