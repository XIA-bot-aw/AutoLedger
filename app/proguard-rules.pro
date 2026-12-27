# 项目未使用反射、序列化或第三方库，R8 全模式可直接裁剪。
# 保留行号方便排查崩溃堆栈。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 枚举仅通过 code 字段自行映射，不使用 valueOf/values 反射，无需额外保留规则。
