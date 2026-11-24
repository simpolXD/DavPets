package com.abyssaldominion.pets.util;

import java.util.*;
import java.util.logging.Logger;

/** Bounded arithmetic AST only: no script engine, reflection, files, or command evaluation. */
public final class Expression {
    private interface Node {double get(Map<String,Double> variables);}
    private final String source;
    private final Node root;
    private Expression(String source,Node root){this.source=source;this.root=root;}
    public static Expression constant(double n){finite(n);return new Expression(Double.toString(n),v->n);}
    public static Expression parse(String input){
        if(input==null||input.isBlank()||input.length()>256)throw new IllegalArgumentException("Formula must contain 1..256 characters");
        var parser=new Parser(input);Node root=parser.expression(0);parser.space();if(parser.pos!=input.length())throw parser.error("Unexpected trailing input");return new Expression(input,root);
    }
    public static Expression parseSafe(String input,double fallback,Logger logger,String context){
        try{return parse(input);}catch(IllegalArgumentException e){throw new IllegalArgumentException(context+": "+e.getMessage(),e);}
    }
    public static Expression parseSafe(String input,Logger logger,String context){return parseSafe(input,0,logger,context);}
    public double eval(double tier){return eval(Map.of("tier",tier,"level",tier));}
    public double eval(Map<String,Double> variables){double n=root.get(variables);finite(n);return n;}
    public String source(){return source;}
    public static Map<String,Double> levelVariables(double tier){return new HashMap<>(Map.of("tier",tier,"level",tier));}
    private static void finite(double n){if(!Double.isFinite(n))throw new IllegalArgumentException("Non-finite formula result");}
    private static final class Parser {
        final String input;int pos,nodes;
        Parser(String input){this.input=input;}
        void bound(int depth){if(depth>24||++nodes>128)throw error("Formula complexity limit exceeded");}
        Node expression(int depth){bound(depth);Node left=term(depth+1);while(true){space();char op=peek();if(op!='+'&&op!='-')return left;pos++;Node a=left,b=term(depth+1);left=op=='+'?v->a.get(v)+b.get(v):v->a.get(v)-b.get(v);}}
        Node term(int depth){bound(depth);Node left=unary(depth+1);while(true){space();char op=peek();if(op!='*'&&op!='/')return left;pos++;Node a=left,b=unary(depth+1);left=op=='*'?v->a.get(v)*b.get(v):v->{double denominator=b.get(v);if(denominator==0)throw error("Division by zero");return a.get(v)/denominator;};}}
        Node unary(int depth){bound(depth);space();if(take('+'))return unary(depth+1);if(take('-')){Node n=unary(depth+1);return v->-n.get(v);}return power(depth+1);}
        Node power(int depth){bound(depth);Node a=primary(depth+1);space();if(!take('^'))return a;Node b=unary(depth+1);return v->{double exponent=b.get(v);if(Math.abs(exponent)>16)throw error("Exponent exceeds 16");return Math.pow(a.get(v),exponent);};}
        Node primary(int depth){bound(depth);space();if(take('(')){Node n=expression(depth+1);space();if(!take(')'))throw error("Expected )");return n;}
            if(take('%')){int end=input.indexOf('%',pos);if(end<0)throw error("Unclosed variable");String name=input.substring(pos,end).toLowerCase(Locale.ROOT);pos=end+1;if(!name.matches("[a-z_][a-z0-9_]{0,63}"))throw error("Invalid variable");return v->{Double n=v.get(name);if(n==null)throw error("Unknown variable "+name);finite(n);return n;};}
            if(Character.isDigit(peek())||peek()=='.'){int start=pos;while(Character.isDigit(peek())||peek()=='.')pos++;double n;try{n=Double.parseDouble(input.substring(start,pos));}catch(NumberFormatException e){throw error("Invalid number");}finite(n);double value=n;return v->value;}
            if(Character.isLetter(peek())){int start=pos;while(Character.isLetter(peek())||peek()=='_')pos++;String fn=input.substring(start,pos).toLowerCase(Locale.ROOT);space();if(!take('('))throw error("Expected function arguments");var args=new ArrayList<Node>();do{if(args.size()>=8)throw error("Too many arguments");args.add(expression(depth+1));space();}while(take(','));if(!take(')'))throw error("Expected )");
                if(fn.equals("min")||fn.equals("max"))return v->{double value=args.getFirst().get(v);for(int i=1;i<args.size();i++)value=fn.equals("min")?Math.min(value,args.get(i).get(v)):Math.max(value,args.get(i).get(v));return value;};
                if(args.size()!=1)throw error("Function requires one argument");Node a=args.getFirst();return switch(fn){case "round"->v->Math.rint(a.get(v));case "floor"->v->Math.floor(a.get(v));case "ceil"->v->Math.ceil(a.get(v));case "abs"->v->Math.abs(a.get(v));case "sqrt"->v->Math.sqrt(a.get(v));default->throw error("Unsupported function "+fn);};}
            throw error("Expected number, variable, or arithmetic function");
        }
        char peek(){return pos<input.length()?input.charAt(pos):'\0';}boolean take(char c){if(peek()!=c)return false;pos++;return true;}void space(){while(Character.isWhitespace(peek()))pos++;}
        IllegalArgumentException error(String msg){return new IllegalArgumentException(msg+" at formula offset "+pos);}
    }
}
