declare module "qrcode/lib/browser" {
  import type { QRCodeOptions } from "qrcode";

  const QRCode: {
    toString(text: string, options: QRCodeOptions & { type: "svg"; width?: number; margin?: number }): Promise<string>;
  };
  export default QRCode;
}
