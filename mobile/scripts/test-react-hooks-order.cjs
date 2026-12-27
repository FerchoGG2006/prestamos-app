// AST static guard against React Error #310 ("Rendered more hooks than during the previous render").
// Verifies that no React component or function in mobile/App.tsx or mobile/src/presentation/**
// calls any React Hook (useState/useEffect/useMemo/useCallback/useRef/useSafeAreaInsets/...)
// inside a conditional/loop or after an early return statement.
const fs = require('node:fs');
const path = require('node:path');
const ts = require('typescript');

function walkTsx(dir, out = []) {
  for (const entry of fs.readdirSync(dir)) {
    const full = path.join(dir, entry);
    const stat = fs.statSync(full);
    if (stat.isDirectory()) {
      if (entry !== 'node_modules' && entry !== 'dist' && entry !== '.expo') {
        walkTsx(full, out);
      }
    } else if (/\.tsx$/.test(entry)) {
      out.push(full);
    }
  }
  return out;
}

function isHookCall(node) {
  if (!ts.isCallExpression(node)) return false;
  const expr = node.expression;
  const name = ts.isIdentifier(expr)
    ? expr.text
    : ts.isPropertyAccessExpression(expr)
      ? expr.name.text
      : '';
  return /^use[A-Z]/.test(name);
}

const mobileRoot = path.resolve(__dirname, '..');
const files = [
  path.join(mobileRoot, 'App.tsx'),
  ...walkTsx(path.join(mobileRoot, 'src', 'presentation')),
];

const violations = [];

function checkBody(file, sf, fnName, body) {
  if (!body || !ts.isBlock(body)) return;
  let firstReturnLine = -1;

  const inspect = (node, conditionalDepth) => {
    if (!node) return;
    if (ts.isFunctionLike(node)) return;
    if (ts.isReturnStatement(node) && conditionalDepth <= 1 && firstReturnLine === -1) {
      firstReturnLine = sf.getLineAndCharacterOfPosition(node.getStart()).line + 1;
    }
    if (isHookCall(node)) {
      const line = sf.getLineAndCharacterOfPosition(node.getStart()).line + 1;
      if (conditionalDepth > 0 || firstReturnLine !== -1) {
        violations.push(
          `${path.relative(mobileRoot, file)}:${line} (${fnName}) calls ${node.expression.getText(sf)} ` +
            `(conditionalDepth=${conditionalDepth}, firstReturnLine=${firstReturnLine})`
        );
      }
    }
    const addsBranch =
      ts.isIfStatement(node) ||
      ts.isConditionalExpression(node) ||
      ts.isSwitchStatement(node) ||
      ts.isForStatement(node) ||
      ts.isForOfStatement(node) ||
      ts.isForInStatement(node) ||
      ts.isWhileStatement(node) ||
      (ts.isBinaryExpression(node) &&
        (node.operatorToken.kind === ts.SyntaxKind.AmpersandAmpersandToken ||
          node.operatorToken.kind === ts.SyntaxKind.BarBarToken));

    ts.forEachChild(node, (child) => inspect(child, conditionalDepth + (addsBranch ? 1 : 0)));
  };

  for (const stmt of body.statements) {
    inspect(stmt, 0);
  }
}

for (const file of files) {
  const src = fs.readFileSync(file, 'utf8');
  const sf = ts.createSourceFile(file, src, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
  const visit = (node) => {
    if (ts.isFunctionDeclaration(node) || ts.isArrowFunction(node) || ts.isFunctionExpression(node)) {
      const fnName =
        ts.isFunctionDeclaration(node) && node.name
          ? node.name.text
          : ts.isVariableDeclaration(node.parent) && ts.isIdentifier(node.parent.name)
            ? node.parent.name.text
            : `anon@${sf.getLineAndCharacterOfPosition(node.getStart()).line + 1}`;
      checkBody(file, sf, fnName, node.body);
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
}

if (violations.length > 0) {
  throw new Error(`React Hooks order violation(s) detected (Error #310 risk):\n  - ${violations.join('\n  - ')}`);
}

console.log(`✅ test-react-hooks-order.cjs: ALL PASSED (${files.length} TSX files verified, 0 hook violations)`);
