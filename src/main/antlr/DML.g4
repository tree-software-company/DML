grammar DML;

@header {
    package parser;
}

file: (statement | modeDeclaration)+;

modeDeclaration
    : 'mode' IDENTIFIER '{' statement* '}'
    ;

statement
    : declaration
    | assignment
    | validation
    | functionCallStatement
    | functionDeclaration
    | importStatement
    | printStatement
    | returnStatement
    | varDeclaration
    | variableDeclaration
    | enumDeclaration
    | classDeclaration
    | classInstanceDeclaration
    | assertStatement
    | timezoneDeclaration
    | durationDeclaration
    | defaultDeclaration
    | ifStatement
    | forStatement
    ;

forStatement
    : 'for' IDENTIFIER 'in' expression block
    ;

ifStatement
    : 'if' '(' expression ')' block ('else' 'if' '(' expression ')' block)* ('else' block)?
    ;

block
    : '{' statement* '}'
    ;

defaultDeclaration
    : 'default' '=' expression ';'
    ;

importStatement
    : 'import' STRING ';'
    ;

functionDeclaration
    : 'function' IDENTIFIER '(' parameterList? ')' '{' statement* '}'
    ;

parameterList
    : IDENTIFIER (',' IDENTIFIER)*
    ;

validation
    : 'regex' IDENTIFIER '=' STRING ';'
    | 'validate' IDENTIFIER 'matches' IDENTIFIER ';'
    ;

declaration
    : TYPE IDENTIFIER ('=' expression)? ';'
    ;

assignment
    : IDENTIFIER '.' IDENTIFIER '=' expression ';'
    ;

functionCallStatement: IDENTIFIER '(' argumentList? ')' ';' ;

printStatement: 'print' '(' expression ')' ';' ;

returnStatement: 'return' expression? ';' ;

varDeclaration: 'var' IDENTIFIER '=' expression ';' ;

variableDeclaration
    : modifier? TYPE IDENTIFIER '=' expression ';'
    ;

timezoneDeclaration
    : 'timezone' IDENTIFIER '=' STRING ';'?
    ;

durationDeclaration
    : 'duration' IDENTIFIER '=' DURATION ';'?
    ;

enumDeclaration
    : 'enum' IDENTIFIER '{' (IDENTIFIER (',' IDENTIFIER)*)? '}'
    ;

classDeclaration
    : 'class' IDENTIFIER '{' classField+ '}'
    ;

classField
    : TYPE IDENTIFIER ';'
    ;

classInstanceDeclaration
    : IDENTIFIER IDENTIFIER '{' classAssignment* '}'
    ;

classAssignment
    : IDENTIFIER '=' expression ';'
    ;

assertStatement
    : 'assert' expression ';'
    ;

expression: orExpression ;

interpolationExpression: expression EOF ;

orExpression
    : andExpression ('||' andExpression)*
    ;

andExpression
    : comparisonExpression ('&&' comparisonExpression)*
    ;

comparisonExpression
    : coalesceExpression (COMPARISON_OPERATOR coalesceExpression)?
    ;

coalesceExpression
    : additionExpression ('??' additionExpression)*
    ;

additionExpression
    : multiplicationExpression (('+' | '-') multiplicationExpression)*
    ;

multiplicationExpression
    : unaryExpression (('*' | '/' | '%') unaryExpression)*
    ;

unaryExpression
    : '!' unaryExpression
    | propertyAccessExpression
    ;

propertyAccessExpression
    : primaryExpression (('.' | '?.') IDENTIFIER)*
    ;

primaryExpression
    : STRING
    | NUMBER
    | BOOLEAN
    | DURATION
    | DATE_OFFSET
    | IDENTIFIER ('(' argumentList? ')')?
    | listExpression
    | mapExpression
    | nowFunction
    | '(' expression ')'
    ;

argumentList: expression (',' expression)* ;

listExpression: '[' (expression (',' expression)*)? ']' ;

mapExpression: '{' (pair (',' pair)*)? '}' ;

pair: STRING ':' expression ;

nowFunction: 'now' '(' STRING? ')' ;

modifier: 'private' ;

TYPE: 'string' | 'number' | 'boolean' | 'list' | 'map' | 'url' | 'file' | 'char' | 'date' | 'datetime' | 'time' ;

DURATION: [0-9]+ ':' [0-9][0-9] ':' [0-9][0-9] ;

DATE_OFFSET: [0-9]+ ('mo' | 'y' | 'w' | 'd' | 'h' | 'm' | 's') ;

BOOLEAN: 'true' | 'false' ;

IDENTIFIER: [a-zA-Z_][a-zA-Z0-9_]* ;

STRING: ('"' (~["\r\n] | '\\"')* '"') | ('\'' (~['\r\n] | '\\\'')* '\'') ;

NUMBER: [0-9]+ ('.' [0-9]+)? ;

COMPARISON_OPERATOR: '==' | '!=' | '>' | '<' | '>=' | '<=' ;

WS: [ \t\r\n]+ -> skip ;

COMMENT: '//' ~[\r\n]* -> skip ;

BLOCK_COMMENT: '/*' .*? '*/' -> skip ;
