export type Styles = {
  facts: string;
  number: string;
  numbers: string;
  text: string;
};

export type ClassNames = keyof Styles;

declare const styles: Styles;

export default styles;
