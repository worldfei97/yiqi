<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="1.0"
    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:wix="http://schemas.microsoft.com/wix/2006/wi">
  <xsl:output method="xml" indent="yes" encoding="UTF-8"/>
  <xsl:key name="yiqi-exe-comp" match="wix:Component[wix:File[substring(@Source, string-length(@Source) - 8) = '\yiqi.exe']]" use="@Id"/>
  <xsl:template match="@*|node()">
    <xsl:copy>
      <xsl:apply-templates select="@*|node()"/>
    </xsl:copy>
  </xsl:template>
  <xsl:template match="wix:Component[key('yiqi-exe-comp', @Id)]"/>
  <xsl:template match="wix:ComponentRef[key('yiqi-exe-comp', @Id)]"/>
</xsl:stylesheet>
