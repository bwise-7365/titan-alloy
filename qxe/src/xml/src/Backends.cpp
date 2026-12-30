#include <qxe/xml/Backends.hpp>
#include <libxml/xmlversion.h>
#include <libxslt/xslt.h>
#include <xercesc/util/XercesVersion.hpp>

namespace qxe::xml {
namespace {
// The GNOME libraries report 1.2.34 as 10234.
std::string dotted(int number) {
    return std::to_string(number / 10000) + '.' + std::to_string((number / 100) % 100) + '.' +
           std::to_string(number % 100);
}
}

base::Components backends() {
    return {
        {"libxml2", LIBXML_DOTTED_VERSION},
        {"libxslt", dotted(xsltLibxsltVersion)},
        {"Xerces-C", XERCES_FULLVERSIONDOT},
    };
}
} // namespace qxe::xml
